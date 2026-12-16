package lab.stock.order;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lab.stock.account.Account;
import lab.stock.account.AccountRepository;
import lab.stock.account.AccountService;
import lab.stock.account.Holding;
import lab.stock.audit.AuditLogger;
import lab.stock.execution.Execution;
import lab.stock.execution.ExecutionRepository;
import lab.stock.execution.OutboxEvent;
import lab.stock.execution.OutboxEventRepository;
import lab.stock.execution.TradeExecuted;
import lab.stock.settlement.BusinessDays;
import lab.stock.stock.StockRepository;
import lab.stock.web.ApiException;

// 주문 접수, 매칭, 정정, 취소.
// 잠금 순서는 항상 종목 → 계좌 → 보유 주식. 종목 행을 잠그니까 같은 종목은 한 번에 하나씩만 매칭된다.
// 매칭할 때 상대 계좌는 잠그지 않는다 (상대 돈과 주식은 결제일에 움직인다). 결제도 계좌 → 보유 주식 순서를 지킨다.
@Service
public class OrderService {

    private final OrderRepository orders;
    private final StockRepository stocks;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final ExecutionRepository executions;
    private final OutboxEventRepository outbox;
    private final AuditLogger audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public OrderService(OrderRepository orders, StockRepository stocks, AccountRepository accounts,
                        AccountService accountService, ExecutionRepository executions, OutboxEventRepository outbox,
                        AuditLogger audit, ApplicationEventPublisher events, Clock clock) {
        this.orders = orders;
        this.stocks = stocks;
        this.accounts = accounts;
        this.accountService = accountService;
        this.executions = executions;
        this.outbox = outbox;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
    }

    @Transactional
    public Order place(Long accountId, String symbol, OrderSide side, long price, long quantity) {
        stocks.findForUpdate(symbol).orElseThrow(() -> ApiException.notFound("stock not found"));
        Account account = accounts.findForUpdate(accountId)
                .orElseThrow(() -> ApiException.notFound("account not found"));

        // 주문 가능 금액·수량 검사. 통과하면 그만큼 묶어 둔다.
        if (side == OrderSide.BUY) {
            long required = Math.multiplyExact(price, quantity);
            if (required > account.availableCash()) {
                throw ApiException.badRequest("not enough cash: available=" + account.availableCash()
                        + ", required=" + required);
            }
            account.hold(required);
        } else {
            Holding holding = accountService.lockHolding(accountId, symbol);
            if (quantity > holding.availableQuantity()) {
                throw ApiException.badRequest("not enough shares: available=" + holding.availableQuantity()
                        + ", required=" + quantity);
            }
            holding.hold(quantity);
        }

        Order order = orders.save(new Order(accountId, symbol, side, price, quantity));
        audit.log(accountId, "ORDER_PLACED",
                "order=" + order.getId() + " " + side + " " + symbol + " " + quantity + "@" + price);

        match(order);
        return order;
    }

    @Transactional
    public Order cancel(Long orderId) {
        Order order = lockOrder(orderId);
        if (!order.getStatus().isActive()) {
            throw ApiException.conflict("order is " + order.getStatus());
        }
        long remaining = order.remaining();
        releaseHold(order, order.getPrice(), remaining);
        order.cancel();
        audit.log(order.getAccountId(), "ORDER_CANCELLED", "order=" + orderId + " remaining=" + remaining);
        return order;
    }

    // 정정: 가격을 바꾸거나 수량을 줄인다.
    // 가격을 바꾸면 시간 우선순위를 잃고 맨 뒤로 간다. 수량만 줄이면 순서는 그대로다.
    // 수량을 늘리는 정정은 안 받는다 (새 주문으로 넣어야 한다).
    @Transactional
    public Order modify(Long orderId, long newPrice, long newQuantity) {
        Order order = lockOrder(orderId);
        if (!order.getStatus().isActive()) {
            throw ApiException.conflict("order is " + order.getStatus());
        }
        if (newQuantity > order.getQuantity()) {
            throw ApiException.badRequest("quantity can only go down, place a new order instead");
        }
        if (newQuantity <= order.getFilledQuantity()) {
            throw ApiException.badRequest("quantity must be more than filled=" + order.getFilledQuantity());
        }

        long oldRemaining = order.remaining();
        long newRemaining = newQuantity - order.getFilledQuantity();

        if (order.getSide() == OrderSide.BUY) {
            Account account = accounts.findForUpdate(order.getAccountId()).orElseThrow();
            long oldHold = order.getPrice() * oldRemaining;
            long newHold = Math.multiplyExact(newPrice, newRemaining);
            if (newHold - oldHold > account.availableCash()) {
                throw ApiException.badRequest("not enough cash: available=" + account.availableCash()
                        + ", required=" + (newHold - oldHold));
            }
            account.release(oldHold);
            account.hold(newHold);
        } else {
            Holding holding = accountService.lockHolding(order.getAccountId(), order.getSymbol());
            holding.release(oldRemaining);
            holding.hold(newRemaining);
        }

        boolean priceChanged = newPrice != order.getPrice();
        String before = order.getQuantity() + "@" + order.getPrice();
        order.changeQuantity(newQuantity);
        if (priceChanged) {
            order.changePrice(newPrice);
        }
        audit.log(order.getAccountId(), "ORDER_MODIFIED",
                "order=" + orderId + " " + before + " -> " + newQuantity + "@" + newPrice);

        // 가격이 바뀌었으면 지금 호가창과 맞는 게 생겼을 수 있다
        if (priceChanged) {
            match(order);
        }
        return order;
    }

    public Order get(Long orderId) {
        return orders.findById(orderId).orElseThrow(() -> ApiException.notFound("order not found"));
    }

    public List<Order> ordersOf(Long accountId) {
        return orders.findByAccountIdOrderByIdDesc(accountId);
    }

    // 가격 우선, 시간 우선으로 반대편 주문과 맞춘다. 체결가는 먼저 호가창에 있던 주문의 가격이다.
    private void match(Order taker) {
        List<Order> book = taker.getSide() == OrderSide.BUY
                ? orders.findSellsToMatch(taker.getSymbol(), taker.getPrice())
                : orders.findBuysToMatch(taker.getSymbol(), taker.getPrice());

        for (Order maker : book) {
            if (taker.remaining() == 0) {
                break;
            }
            // 내 주문끼리는 맞추지 않는다 (자전거래 방지)
            if (maker.getAccountId().equals(taker.getAccountId())) {
                continue;
            }
            long qty = Math.min(taker.remaining(), maker.remaining());
            long price = maker.getPrice();
            Order buy = taker.getSide() == OrderSide.BUY ? taker : maker;
            Order sell = taker.getSide() == OrderSide.BUY ? maker : taker;

            buy.fill(qty);
            sell.fill(qty);

            // 매수자는 주문 가격으로 돈을 묶어 뒀는데 더 싸게 체결되면 차액을 바로 풀어 준다
            long overHeld = (buy.getPrice() - price) * qty;
            if (overHeld > 0) {
                accounts.findForUpdate(buy.getAccountId()).orElseThrow().release(overHeld);
            }

            LocalDate tradeDate = LocalDate.now(clock);
            Execution e = executions.save(new Execution(taker.getSymbol(), buy.getId(), sell.getId(),
                    buy.getAccountId(), sell.getAccountId(), price, qty,
                    tradeDate, BusinessDays.plus(tradeDate, 2)));

            String detail = "execution=" + e.getId() + " " + taker.getSymbol() + " " + qty + "@" + price
                    + " settle=" + e.getSettlementDate();
            audit.log(buy.getAccountId(), "TRADE_EXECUTED", "BUY order=" + buy.getId() + " " + detail);
            audit.log(sell.getAccountId(), "TRADE_EXECUTED", "SELL order=" + sell.getId() + " " + detail);
            OutboxEvent row = outbox.save(new OutboxEvent(e.getId(), taker.getSymbol(), price));
            events.publishEvent(new TradeExecuted(row.getId(), e.getId(), taker.getSymbol(), price));
        }
    }

    // 종목을 먼저 잠그고 나서 주문을 읽는다. 순서를 반대로 하면 매칭 중인 주문을 읽을 수 있다.
    private Order lockOrder(Long orderId) {
        String symbol = orders.findSymbolById(orderId)
                .orElseThrow(() -> ApiException.notFound("order not found"));
        stocks.findForUpdate(symbol);
        return orders.findForUpdate(orderId).orElseThrow();
    }

    private void releaseHold(Order order, long price, long qty) {
        if (order.getSide() == OrderSide.BUY) {
            accounts.findForUpdate(order.getAccountId()).orElseThrow().release(price * qty);
        } else {
            accountService.lockHolding(order.getAccountId(), order.getSymbol()).release(qty);
        }
    }
}
