package lab.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import lab.stock.account.AccountService;
import lab.stock.order.OrderService;
import lab.stock.order.OrderSide;
import lab.stock.settlement.SettlementService;
import lab.stock.stock.Stock;
import lab.stock.stock.StockRepository;

// 결제와 매도 주문이 같은 계좌를 동시에 건드리면 데드락이 났다.
// 매도 주문은 계좌 → 보유 주식 순서로 잠그는데, 결제의 매도자 쪽은 보유 주식 → 계좌 순서로 잠갔다.
// 결제를 돌리는 동안 매도 주문을 같이 넣고, 이걸 여러 번 반복해서 그 틈을 노린다.
// 결제는 결제일이 된 체결을 전부 처리하니까, 다른 테스트와 DB 를 따로 쓰려고 설정 값을 하나 다르게 줬다.
@SpringBootTest(properties = "spring.application.name=deadlock-test")
@Import(TestInfra.class)
class DeadlockTest {

    private static final LocalDate SETTLEMENT_DATE = LocalDate.of(2026, 12, 10);

    @Autowired
    OrderService orderService;

    @Autowired
    AccountService accountService;

    @Autowired
    SettlementService settlementService;

    @Autowired
    StockRepository stocks;

    @Test
    void settlementAndSellOrder_onSameAccount_doNotDeadlock() throws Exception {
        int rounds = 30;   // 고치기 전에는 100번 중 23~35번 데드락이 났다
        int pairs = 8;   // 한 번 결제할 때 체결 8건, 매도자 8명이 동시에 주문

        List<String> syms = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            // 매도자마다 종목을 따로 둬서 종목 잠금에 줄 서지 않고 정말 동시에 들어가게 한다
            syms.add("DL" + i);
            stocks.save(new Stock("DL" + i, "deadlock test"));
        }

        ExecutorService pool = Executors.newFixedThreadPool(pairs + 1);
        List<String> errors = new ArrayList<>();

        for (int r = 0; r < rounds; r++) {
            List<Long> sellers = new ArrayList<>();
            for (int i = 0; i < pairs; i++) {
                long buyer = accountService.open("buyer" + r + "-" + i).getId();
                accountService.deposit(buyer, 1_000_000);
                long seller = accountService.open("seller" + r + "-" + i).getId();
                accountService.transferIn(seller, syms.get(i), 1_000);
                // 체결 하나를 만들어 둔다 (결제일 12-10)
                orderService.place(seller, syms.get(i), OrderSide.SELL, 70_000, 1);
                orderService.place(buyer, syms.get(i), OrderSide.BUY, 70_000, 1);
                sellers.add(seller);
            }

            // 결제가 끝날 때까지 매도자들이 매도 주문을 계속 낸다. 살 사람이 없는 가격이라 체결은 안 된다.
            CountDownLatch start = new CountDownLatch(1);
            AtomicBoolean settling = new AtomicBoolean(true);
            List<Future<?>> tasks = new ArrayList<>();
            tasks.add(pool.submit(() -> {
                start.await();
                try {
                    settlementService.run(SETTLEMENT_DATE);
                } finally {
                    settling.set(false);
                }
                return null;
            }));
            for (int i = 0; i < pairs; i++) {
                long seller = sellers.get(i);
                String sym = syms.get(i);
                tasks.add(pool.submit(() -> {
                    start.await();
                    while (settling.get()) {
                        orderService.place(seller, sym, OrderSide.SELL, 999_000, 1);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : tasks) {
                try {
                    f.get();
                } catch (Exception ex) {
                    errors.add("round " + r + ": " + ex.getCause());
                }
            }
        }
        pool.shutdown();

        errors.forEach(System.out::println);
        assertThat(errors).isEmpty();
    }
}
