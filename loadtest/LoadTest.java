import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

// 주문 서버 부하 측정.
// 매수 계좌와 매도 계좌를 반씩 만들고, 같은 가격(70,000원) 1주 주문을 번갈아 보낸다.
// 그래서 주문 둘 중 하나는 들어오자마자 체결된다(체결, 아웃박스, Kafka 통보까지 지나간다).
//
// 실행: java LoadTest.java <종목 수> <동시 요청 수> <주문 수> <실행 이름> [제한 시간(초)]
// 제한 시간을 주면 그 시간이 지난 뒤에는 새 주문을 보내지 않는다.
public class LoadTest {

    static final String BASE = "http://localhost:8080";
    static final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    public static void main(String[] args) throws Exception {
        int symbols = Integer.parseInt(args[0]);
        int concurrency = Integer.parseInt(args[1]);
        final int planned = Integer.parseInt(args[2]);
        int total = planned;
        String run = args[3];
        long limitSeconds = args.length > 4 ? Long.parseLong(args[4]) : 3600;
        int accountsPerSide = 50;

        // 준비: 종목, 계좌, 예수금, 주식
        String[] symbolCodes = new String[symbols];
        for (int i = 0; i < symbols; i++) {
            symbolCodes[i] = run + String.format("%02d", i);
            post("/stocks", "{\"symbol\":\"" + symbolCodes[i] + "\",\"name\":\"load " + i + "\"}");
        }
        long[] buyers = new long[accountsPerSide];
        long[] sellers = new long[accountsPerSide];
        for (int i = 0; i < accountsPerSide; i++) {
            buyers[i] = openAccount("buyer-" + run + "-" + i);
            sellers[i] = openAccount("seller-" + run + "-" + i);
            post("/accounts/" + buyers[i] + "/deposits", "{\"amount\":100000000000}");
            for (String s : symbolCodes) {
                post("/accounts/" + sellers[i] + "/transfers-in", "{\"symbol\":\"" + s + "\",\"quantity\":1000000}");
            }
        }

        // 측정
        long[] latencyNanos = new long[planned];
        AtomicInteger next = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch done = new CountDownLatch(concurrency);
        AtomicInteger sent = new AtomicInteger();
        long start = System.nanoTime();
        long deadline = start + limitSeconds * 1_000_000_000L;
        for (int t = 0; t < concurrency; t++) {
            pool.submit(() -> {
                int i;
                while (System.nanoTime() < deadline && (i = next.getAndIncrement()) < planned) {
                    sent.incrementAndGet();
                    boolean buy = i % 2 == 0;
                    long account = buy ? buyers[(i / 2) % accountsPerSide] : sellers[(i / 2) % accountsPerSide];
                    String symbol = symbolCodes[(i / 2) % symbols];
                    String body = "{\"accountId\":" + account + ",\"symbol\":\"" + symbol + "\",\"side\":\""
                            + (buy ? "BUY" : "SELL") + "\",\"price\":70000,\"quantity\":1}";
                    long t0 = System.nanoTime();
                    try {
                        int status = send("/orders", body, run + "-" + i).statusCode();
                        if (status != 201) {
                            failed.incrementAndGet();
                        }
                    } catch (Exception e) {
                        failed.incrementAndGet();
                    }
                    latencyNanos[i] = System.nanoTime() - t0;
                }
                done.countDown();
            });
        }
        done.await();
        double seconds = (System.nanoTime() - start) / 1e9;
        pool.shutdown();

        total = sent.get();
        long[] sorted = Arrays.copyOf(latencyNanos, total);
        Arrays.sort(sorted);
        System.out.printf("run=%s symbols=%d concurrency=%d orders=%d failed=%d seconds=%.2f tps=%.0f p50=%.1fms p95=%.1fms p99=%.1fms max=%.1fms%n",
                run, symbols, concurrency, total, failed.get(), seconds, total / seconds,
                ms(sorted, 0.50), ms(sorted, 0.95), ms(sorted, 0.99), sorted[total - 1] / 1e6);
    }

    static double ms(long[] sorted, double p) {
        return sorted[(int) Math.ceil(sorted.length * p) - 1] / 1e6;
    }

    static long openAccount(String name) throws Exception {
        String body = post("/accounts", "{\"ownerName\":\"" + name + "\"}");
        // {"id":12,"ownerName":...
        String rest = body.substring(body.indexOf("\"id\":") + 5);
        return Long.parseLong(rest.substring(0, rest.indexOf(',')));
    }

    static String post(String path, String json) throws Exception {
        HttpResponse<String> res = send(path, json, null);
        if (res.statusCode() >= 300) {
            throw new IllegalStateException(path + " -> " + res.statusCode() + " " + res.body());
        }
        return res.body();
    }

    static HttpResponse<String> send(String path, String json, String orderKey) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(BASE + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (orderKey != null) {
            req.header("X-Order-Key", orderKey);
        }
        return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
}
