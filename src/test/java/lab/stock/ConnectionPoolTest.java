package lab.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import lab.stock.account.AccountService;
import lab.stock.order.OrderService;
import lab.stock.order.OrderSide;
import lab.stock.stock.Stock;
import lab.stock.stock.StockRepository;

// 부하 측정에서 동시 요청이 DB 커넥션 수(10개)를 넘자 서버가 30초씩 멈췄다.
// 체결 통보가 주문 트랜잭션의 커넥션을 쥔 채로 커넥션을 하나 더 잡았기 때문이다.
// 여기서는 커넥션을 2개로 줄이고 체결을 동시에 8개씩 일으켜서 그 상황을 다시 만든다.
@SpringBootTest(properties = {
        "spring.datasource.hikari.maximum-pool-size=2",
        "spring.datasource.hikari.connection-timeout=3000"
})
@Import(TestInfra.class)
class ConnectionPoolTest {

    @Autowired
    OrderService orderService;

    @Autowired
    AccountService accountService;

    @Autowired
    StockRepository stocks;

    @Test
    void manyTradesAtOnce_doNotRunOutOfConnections() throws Exception {
        int threads = 8;
        int roundsPerThread = 5;

        // 스레드마다 종목, 매수 계좌, 매도 계좌를 따로 둬서 종목 잠금에 줄 서지 않게 한다
        List<String> syms = new ArrayList<>();
        List<Long> buyers = new ArrayList<>();
        List<Long> sellers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String sym = "P" + i;
            stocks.save(new Stock(sym, "pool test"));
            long buyer = accountService.open("buyer" + i).getId();
            accountService.deposit(buyer, 10_000_000);
            long seller = accountService.open("seller" + i).getId();
            accountService.transferIn(seller, sym, 100);
            syms.add(sym);
            buyers.add(buyer);
            sellers.add(seller);
        }

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int n = i;
            results.add(pool.submit(() -> {
                start.await();
                for (int r = 0; r < roundsPerThread; r++) {
                    orderService.place(sellers.get(n), syms.get(n), OrderSide.SELL, 70_000, 1);
                    orderService.place(buyers.get(n), syms.get(n), OrderSide.BUY, 70_000, 1);   // 바로 체결
                }
                return null;
            }));
        }
        long t0 = System.nanoTime();
        start.countDown();
        for (Future<?> f : results) {
            f.get();   // 커넥션을 못 얻으면 여기서 예외가 나온다
        }
        pool.shutdown();
        long millis = (System.nanoTime() - t0) / 1_000_000;

        // 40건이 3초(커넥션 대기 시간) 안에 끝나야 한다
        assertThat(millis).isLessThan(3_000);
    }
}
