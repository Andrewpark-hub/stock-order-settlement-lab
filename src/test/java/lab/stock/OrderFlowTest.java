package lab.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import lab.stock.execution.Execution;
import lab.stock.execution.ExecutionRepository;
import lab.stock.execution.OutboxEvent;
import lab.stock.execution.OutboxEventRepository;
import lab.stock.execution.TradeExecutedPublisher;
import lab.stock.order.OrderService;
import lab.stock.order.OrderSide;
import lab.stock.web.ApiException;

// 테스트마다 종목을 새로 만들어서 호가창이 서로 안 섞이게 한다.
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfra.class)
class OrderFlowTest {

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    MockMvc mvc;

    @Autowired
    OrderService orderService;

    @Autowired
    ExecutionRepository executions;

    @Autowired
    OutboxEventRepository outbox;

    @Autowired
    TradeExecutedPublisher publisher;

    // ---------- 계좌와 주문 가능 금액·수량 ----------

    @Test
    void openAccountAndDeposit_showsAvailableCash() throws Exception {
        long id = openAccount("alice", 1_000_000);
        mvc.perform(get("/accounts/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cash").value(1_000_000))
                .andExpect(jsonPath("$.availableCash").value(1_000_000));
    }

    @Test
    void buyMoreThanCash_isRejected() throws Exception {
        String sym = newStock();
        long id = openAccount("alice", 100_000);
        order(id, sym, "BUY", 70_000, 2)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("not enough cash: available=100000, required=140000"));
    }

    @Test
    void sellMoreThanHolding_isRejected() throws Exception {
        String sym = newStock();
        long id = openAccount("bob", 0);
        transferIn(id, sym, 5);
        order(id, sym, "SELL", 70_000, 6)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("not enough shares: available=5, required=6"));
    }

    @Test
    void openOrders_lockCashAndShares() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 1_000_000);
        long seller = openAccount("bob", 0);
        transferIn(seller, sym, 10);

        order(buyer, sym, "BUY", 60_000, 10).andExpect(status().isCreated());
        order(seller, sym, "SELL", 70_000, 4).andExpect(status().isCreated());

        // 안 맞는 가격이라 둘 다 호가창에 남고, 그만큼 묶인다
        mvc.perform(get("/accounts/" + buyer))
                .andExpect(jsonPath("$.cashOnHold").value(600_000))
                .andExpect(jsonPath("$.availableCash").value(400_000));
        mvc.perform(get("/accounts/" + seller))
                .andExpect(jsonPath("$.holdings[0].quantity").value(10))
                .andExpect(jsonPath("$.holdings[0].quantityOnHold").value(4));
        // 남은 6주로는 7주를 못 판다
        order(seller, sym, "SELL", 70_000, 7).andExpect(status().isBadRequest());
    }

    // ---------- 매칭 ----------

    @Test
    void pricePriority_cheaperSellFillsFirst() throws Exception {
        String sym = newStock();
        long s1 = seller(sym, 10);
        long s2 = seller(sym, 10);
        long expensive = orderId(order(s1, sym, "SELL", 70_100, 10));
        long cheap = orderId(order(s2, sym, "SELL", 70_000, 10));

        long buyer = openAccount("alice", 10_000_000);
        order(buyer, sym, "BUY", 70_100, 10)
                .andExpect(jsonPath("$.status").value("FILLED"));

        mvc.perform(get("/orders/" + cheap)).andExpect(jsonPath("$.status").value("FILLED"));
        mvc.perform(get("/orders/" + expensive)).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void timePriority_samePriceEarlierFillsFirst() throws Exception {
        String sym = newStock();
        long s1 = seller(sym, 10);
        long s2 = seller(sym, 10);
        long first = orderId(order(s1, sym, "SELL", 70_000, 10));
        long second = orderId(order(s2, sym, "SELL", 70_000, 10));

        long buyer = openAccount("alice", 10_000_000);
        order(buyer, sym, "BUY", 70_000, 10);

        mvc.perform(get("/orders/" + first)).andExpect(jsonPath("$.status").value("FILLED"));
        mvc.perform(get("/orders/" + second)).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void partialFill_restStaysInOrderbook() throws Exception {
        String sym = newStock();
        long s = seller(sym, 3);
        order(s, sym, "SELL", 70_000, 3);

        long buyer = openAccount("alice", 10_000_000);
        long buyId = orderId(order(buyer, sym, "BUY", 70_000, 10)
                .andExpect(jsonPath("$.status").value("PARTIALLY_FILLED"))
                .andExpect(jsonPath("$.filledQuantity").value(3)));

        mvc.perform(get("/stocks/" + sym + "/orderbook"))
                .andExpect(jsonPath("$.asks.length()").value(0))
                .andExpect(jsonPath("$.bids[0].price").value(70_000))
                .andExpect(jsonPath("$.bids[0].quantity").value(7));
        mvc.perform(get("/accounts/" + buyer + "/orders"))
                .andExpect(jsonPath("$[0].id").value(buyId));
    }

    @Test
    void tradeAtRestingPrice_buyerGetsDifferenceBack() throws Exception {
        String sym = newStock();
        long s = seller(sym, 10);
        order(s, sym, "SELL", 69_000, 10);

        // 70,000원에 사겠다고 냈는데 69,000원짜리 매도가 먼저 있었다 → 69,000원에 체결
        long buyer = openAccount("alice", 1_000_000);
        order(buyer, sym, "BUY", 70_000, 10);

        mvc.perform(get("/accounts/" + buyer + "/executions"))
                .andExpect(jsonPath("$[0].price").value(69_000))
                .andExpect(jsonPath("$[0].settlementDate").value("2026-12-10"));
        // 700,000원을 묶었다가 10,000원은 바로 풀린다. 690,000원은 결제일까지 묶여 있다
        mvc.perform(get("/accounts/" + buyer))
                .andExpect(jsonPath("$.cash").value(1_000_000))
                .andExpect(jsonPath("$.cashOnHold").value(690_000));
    }

    @Test
    void sameAccountOrders_doNotMatch() throws Exception {
        String sym = newStock();
        long me = openAccount("alice", 10_000_000);
        transferIn(me, sym, 10);
        order(me, sym, "SELL", 70_000, 10);
        order(me, sym, "BUY", 70_000, 10).andExpect(jsonPath("$.status").value("OPEN"));
    }

    // ---------- 정정·취소 ----------

    @Test
    void cancel_releasesHold_andFilledOrderCannotBeCancelled() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 1_000_000);
        long open = orderId(order(buyer, sym, "BUY", 50_000, 10));

        mvc.perform(delete("/orders/" + open)).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/accounts/" + buyer)).andExpect(jsonPath("$.cashOnHold").value(0));
        mvc.perform(delete("/orders/" + open))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("order is CANCELLED"));

        long s = seller(sym, 1);
        long filled = orderId(order(s, sym, "SELL", 50_000, 1));
        order(buyer, sym, "BUY", 50_000, 1);
        mvc.perform(delete("/orders/" + filled))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("order is FILLED"));
    }

    @Test
    void modifyPrice_losesTimePriority() throws Exception {
        String sym = newStock();
        long s1 = seller(sym, 10);
        long s2 = seller(sym, 10);
        long first = orderId(order(s1, sym, "SELL", 70_000, 10));
        long second = orderId(order(s2, sym, "SELL", 70_000, 10));

        // 첫 번째가 가격을 바꿨다가 되돌리면 두 번째 뒤로 간다
        modify(first, 70_500, 10).andExpect(status().isOk());
        modify(first, 70_000, 10).andExpect(status().isOk());

        long buyer = openAccount("alice", 10_000_000);
        order(buyer, sym, "BUY", 70_000, 10);
        mvc.perform(get("/orders/" + second)).andExpect(jsonPath("$.status").value("FILLED"));
        mvc.perform(get("/orders/" + first)).andExpect(jsonPath("$.status").value("OPEN"));
    }

    @Test
    void modifyPrice_canMatchRightAway() throws Exception {
        String sym = newStock();
        long s = seller(sym, 10);
        order(s, sym, "SELL", 70_000, 10);

        long buyer = openAccount("alice", 1_000_000);
        long buyId = orderId(order(buyer, sym, "BUY", 65_000, 10));
        modify(buyId, 70_000, 10).andExpect(jsonPath("$.status").value("FILLED"));
        mvc.perform(get("/accounts/" + buyer)).andExpect(jsonPath("$.cashOnHold").value(700_000));
    }

    @Test
    void modifyQuantity_onlyDown_andReleasesHold() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 1_000_000);
        long id = orderId(order(buyer, sym, "BUY", 50_000, 10));

        modify(id, 50_000, 4).andExpect(jsonPath("$.quantity").value(4));
        mvc.perform(get("/accounts/" + buyer)).andExpect(jsonPath("$.cashOnHold").value(200_000));

        modify(id, 50_000, 5)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("quantity can only go down, place a new order instead"));
    }

    @Test
    void modifyToHigherPrice_needsEnoughCash() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 500_000);
        long id = orderId(order(buyer, sym, "BUY", 50_000, 10));
        modify(id, 60_000, 10)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("not enough cash: available=0, required=100000"));
    }

    // ---------- T+2 결제 ----------

    @Test
    void settlement_movesCashAndSharesOnTPlus2() throws Exception {
        String sym = newStock();
        long seller = seller(sym, 10);
        long buyer = openAccount("alice", 1_000_000);
        order(seller, sym, "SELL", 70_000, 10);
        order(buyer, sym, "BUY", 70_000, 10);

        // T+1(12-09)에는 아직 아무것도 안 바뀐다
        mvc.perform(post("/settlements/run").param("date", "2026-12-09"));
        mvc.perform(get("/accounts/" + buyer))
                .andExpect(jsonPath("$.cash").value(1_000_000))
                .andExpect(jsonPath("$.holdings.length()").value(0));

        // T+2(12-10)에 결제
        mvc.perform(post("/settlements/run").param("date", "2026-12-10")).andExpect(status().isOk());
        mvc.perform(get("/accounts/" + buyer))
                .andExpect(jsonPath("$.cash").value(300_000))
                .andExpect(jsonPath("$.cashOnHold").value(0))
                .andExpect(jsonPath("$.holdings[0].quantity").value(10));
        mvc.perform(get("/accounts/" + seller))
                .andExpect(jsonPath("$.cash").value(700_000))
                .andExpect(jsonPath("$.holdings[0].quantity").value(0))
                .andExpect(jsonPath("$.holdings[0].quantityOnHold").value(0));
        mvc.perform(get("/accounts/" + buyer + "/executions"))
                .andExpect(jsonPath("$[0].settled").value(true));

        // 한 번 더 돌려도 두 번 결제되지 않는다
        mvc.perform(post("/settlements/run").param("date", "2026-12-10"));
        mvc.perform(get("/accounts/" + buyer)).andExpect(jsonPath("$.cash").value(300_000));
    }

    // ---------- Redis ----------

    @Test
    void sameOrderKeyTwice_secondIsRejected() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 1_000_000);
        String key = "key-" + sym;
        orderWithKey(buyer, sym, 50_000, 1, key).andExpect(status().isCreated());
        orderWithKey(buyer, sym, 50_000, 1, key)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("duplicate order key"));
        mvc.perform(get("/accounts/" + buyer + "/orders")).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void rejectedOrder_freesItsKey() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 10_000);
        String key = "key-" + sym;
        orderWithKey(buyer, sym, 50_000, 1, key).andExpect(status().isBadRequest());
        mvc.perform(post("/accounts/" + buyer + "/deposits").contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":100000}"));
        orderWithKey(buyer, sym, 50_000, 1, key).andExpect(status().isCreated());
    }

    @Test
    void lastPrice_isCachedInRedis() throws Exception {
        String sym = newStock();
        long s = seller(sym, 10);
        long buyer = openAccount("alice", 10_000_000);
        order(s, sym, "SELL", 71_000, 5);
        order(buyer, sym, "BUY", 71_000, 5);
        // 현재가는 outbox 스레드가 따로 올리니까 잠깐 기다린다
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mvc.perform(get("/stocks/" + sym + "/orderbook")).andExpect(jsonPath("$.lastPrice").value(71_000)));
    }

    // ---------- Kafka ----------

    @Test
    void trade_sendsNoticeToBothSidesThroughKafka() throws Exception {
        String sym = newStock();
        long s = seller(sym, 10);
        long buyer = openAccount("alice", 10_000_000);
        order(s, sym, "SELL", 70_000, 10);
        order(buyer, sym, "BUY", 70_000, 10);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            mvc.perform(get("/accounts/" + buyer + "/notices"))
                    .andExpect(jsonPath("$[0].message").value("매수 체결 " + sym + " 10주 @ 70000원"));
            mvc.perform(get("/accounts/" + s + "/notices"))
                    .andExpect(jsonPath("$[0].message").value("매도 체결 " + sym + " 10주 @ 70000원"));
        });
    }

    // ---------- 감사 로그 ----------

    @Test
    void auditLog_recordsEveryStepInOrder() throws Exception {
        String sym = newStock();
        long s = seller(sym, 10);
        long buyer = openAccount("alice", 1_000_000);
        order(s, sym, "SELL", 70_000, 10);
        long id = orderId(order(buyer, sym, "BUY", 70_000, 4));
        long id2 = orderId(order(buyer, sym, "BUY", 60_000, 2));
        modify(id2, 60_000, 1);
        mvc.perform(delete("/orders/" + id2));
        mvc.perform(post("/settlements/run").param("date", "2026-12-10"));

        String body = mvc.perform(get("/accounts/" + buyer + "/audit-logs"))
                .andReturn().getResponse().getContentAsString();
        List<String> actions = JsonPath.read(body, "$[*].action");
        assertThat(actions).containsExactly("ACCOUNT_OPENED", "CASH_DEPOSITED", "ORDER_PLACED",
                "TRADE_EXECUTED", "ORDER_PLACED", "ORDER_MODIFIED", "ORDER_CANCELLED", "SETTLED");
        assertThat(id).isPositive();
    }

    // ---------- 동시성 ----------

    @Test
    void tenBuysAtOnce_onlyAsManyAsCashAllows() throws Exception {
        // 종목을 10개로 나눠야 종목 잠금이 아니라 계좌 잠금이 막는지 볼 수 있다
        List<String> syms = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            syms.add(newStock());
        }
        long buyer = openAccount("alice", 500_000);   // 100,000원짜리 주문 5개만 된다

        ExecutorService pool = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (String sym : syms) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    orderService.place(buyer, sym, OrderSide.BUY, 100_000, 1);
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int accepted = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) {
                accepted++;
            }
        }
        pool.shutdown();

        assertThat(accepted).isEqualTo(5);
        mvc.perform(get("/accounts/" + buyer))
                .andExpect(jsonPath("$.cashOnHold").value(500_000))
                .andExpect(jsonPath("$.availableCash").value(0));
    }

    // ---------- 아웃박스 ----------

    @Test
    void outbox_savesAndMarksPublishedOnTrade() throws Exception {
        String sym = newStock();
        long seller = seller(sym, 5);
        long buyer = openAccount("alice", 1_000_000);
        order(seller, sym, "SELL", 70_000, 5).andExpect(status().isCreated());
        order(buyer, sym, "BUY", 70_000, 5).andExpect(status().isCreated());

        List<Execution> list = executions.findAll().stream()
                .filter(e -> sym.equals(e.getSymbol()))
                .toList();
        assertThat(list).hasSize(1);
        // 발행은 outbox 스레드가 따로 하니까 잠깐 기다린다
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            OutboxEvent row = outbox.findByExecutionId(list.get(0).getId()).orElseThrow();
            assertThat(row.isPublished()).isTrue();
            assertThat(row.getPublishedAt()).isNotNull();
        });
    }

    @Test
    void outbox_republishesUnpublishedEventAfterCrash() throws Exception {
        String sym = newStock();
        long buyer = openAccount("alice", 1_000_000);
        long seller = seller(sym, 5);

        // 커밋 직후 서버가 죽어 메모리 이벤트가 유실된 상태를 DB 행으로 재현
        Execution e = executions.save(new Execution(sym, 1L, 2L, buyer, seller, 75_000, 3,
                LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10)));
        OutboxEvent pending = outbox.save(new OutboxEvent(e.getId(), sym, 75_000));
        assertThat(pending.isPublished()).isFalse();

        int sent = publisher.publishPending();
        assertThat(sent).isGreaterThanOrEqualTo(1);
        assertThat(outbox.findById(pending.getId()).orElseThrow().isPublished()).isTrue();

        mvc.perform(get("/stocks/" + sym + "/orderbook"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastPrice").value(75_000));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            mvc.perform(get("/accounts/" + buyer + "/notices"))
                    .andExpect(jsonPath("$.length()").value(1));
            mvc.perform(get("/accounts/" + seller + "/notices"))
                    .andExpect(jsonPath("$.length()").value(1));
        });

        // 이미 발행된 행은 다시 보내지 않는다
        assertThat(publisher.publishPending()).isEqualTo(0);
    }

    // ---------- 도우미 ----------

    private String newStock() throws Exception {
        String sym = String.format("T%05d", SEQ.incrementAndGet());
        mvc.perform(post("/stocks").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"symbol\":\"" + sym + "\",\"name\":\"test\"}"))
                .andExpect(status().isCreated());
        return sym;
    }

    private long openAccount(String name, long cash) throws Exception {
        String body = mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerName\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(body, "$.id")).longValue();
        if (cash > 0) {
            mvc.perform(post("/accounts/" + id + "/deposits").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"amount\":" + cash + "}")).andExpect(status().isOk());
        }
        return id;
    }

    private long seller(String sym, long shares) throws Exception {
        long id = openAccount("seller", 0);
        transferIn(id, sym, shares);
        return id;
    }

    private void transferIn(long accountId, String sym, long qty) throws Exception {
        mvc.perform(post("/accounts/" + accountId + "/transfers-in").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"symbol\":\"" + sym + "\",\"quantity\":" + qty + "}"))
                .andExpect(status().isOk());
    }

    private ResultActions order(long accountId, String sym, String side, long price, long qty) throws Exception {
        return mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON)
                .content(orderJson(accountId, sym, side, price, qty)));
    }

    private ResultActions orderWithKey(long accountId, String sym, long price, long qty, String key) throws Exception {
        return mvc.perform(post("/orders").header("X-Order-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(orderJson(accountId, sym, "BUY", price, qty)));
    }

    private String orderJson(long accountId, String sym, String side, long price, long qty) {
        return "{\"accountId\":" + accountId + ",\"symbol\":\"" + sym + "\",\"side\":\"" + side
                + "\",\"price\":" + price + ",\"quantity\":" + qty + "}";
    }

    private ResultActions modify(long orderId, long price, long qty) throws Exception {
        return mvc.perform(patch("/orders/" + orderId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"price\":" + price + ",\"quantity\":" + qty + "}"));
    }

    private long orderId(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }
}
