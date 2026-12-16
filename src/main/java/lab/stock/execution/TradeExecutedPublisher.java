package lab.stock.execution;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

// 주문 트랜잭션과 함께 저장된 아웃박스 행을 커밋 뒤에 Redis·Kafka 로 내보낸다.
// 커밋 직후 서버가 죽거나 브로커가 잠깐 끊겨도 published=false 행을 주기적으로 다시 보낸다.
//
// 보내는 일은 주문을 받은 스레드가 아니라 outbox 스레드 하나가 한다.
// 처음엔 주문 스레드에서 바로 보냈는데, 커밋 뒤에도 주문 트랜잭션의 커넥션을 아직 쥔 채로
// 새 트랜잭션을 열어서 커넥션을 하나 더 잡았다. 동시 주문이 커넥션 수(10개)를 넘으면
// 모든 요청이 두 번째 커넥션을 기다리며 30초씩 멈췄다 (ConnectionPoolTest).
@Component
public class TradeExecutedPublisher {

    public static final String TOPIC = "executions";

    private static final Logger log = LoggerFactory.getLogger(TradeExecutedPublisher.class);

    private final OutboxEventRepository outbox;
    private final StringRedisTemplate redis;
    private final KafkaTemplate<String, String> kafka;

    public TradeExecutedPublisher(OutboxEventRepository outbox, StringRedisTemplate redis,
                                  KafkaTemplate<String, String> kafka) {
        this.outbox = outbox;
        this.redis = redis;
        this.kafka = kafka;
    }

    // outbox 스레드에는 원래 트랜잭션이 없어서 REQUIRES_NEW 로 새로 연다 (스프링이 이 리스너에는 이것만 허용한다)
    // 이 체결 하나만 보내지 않고 쌓여 있는 것을 한꺼번에 보낸다. 체결이 몰리면 앞의 이벤트가 뒤의 행까지
    // 같이 보내 주니까, 뒤의 이벤트는 이미 보낸 걸 확인하고 바로 끝난다.
    @Async(OutboxConfig.EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTrade(TradeExecuted event) {
        boolean alreadySent = outbox.findById(event.outboxId()).map(OutboxEvent::isPublished).orElse(true);
        if (!alreadySent) {
            publishPending();
        }
    }

    // 안 나간 행을 100개까지 한꺼번에 보낸다.
    // 처음엔 한 건 보내고 Kafka 응답을 기다린 뒤 다음 건을 보내서 초당 약 125건밖에 못 보냈다.
    // 지금은 100건을 다 보내 놓고 응답은 마지막에 모아서 기다린다.
    @Scheduled(fixedDelay = 2000)
    @Transactional
    public int publishPending() {
        List<OutboxEvent> pending = outbox.findTop100ByPublishedFalseOrderByIdAsc();
        if (pending.isEmpty()) {
            return 0;
        }

        List<CompletableFuture<?>> sends = new ArrayList<>();
        Map<String, Long> lastPrice = new LinkedHashMap<>();
        for (OutboxEvent row : pending) {
            // 키를 종목 코드로 주면 같은 종목 체결은 같은 파티션에 순서대로 쌓인다
            sends.add(kafka.send(TOPIC, row.getSymbol(), String.valueOf(row.getExecutionId())));
            lastPrice.put(row.getSymbol(), row.getPrice());   // id 순서라서 마지막 값이 가장 최근 체결가
        }

        int sent = 0;
        for (int i = 0; i < pending.size(); i++) {
            OutboxEvent row = pending.get(i);
            try {
                sends.get(i).get(5, TimeUnit.SECONDS);
                row.markPublished();
                sent++;
            } catch (Exception ex) {
                // 실패한 행은 published=false 로 남아서 2초 뒤에 다시 보낸다
                log.warn("outbox {} publish failed, will retry: {}", row.getId(), ex.getMessage());
            }
        }
        // 현재가 = 마지막 체결가. 종목마다 한 번만 쓴다.
        lastPrice.forEach((symbol, price) -> redis.opsForValue().set("price:" + symbol, String.valueOf(price)));
        outbox.saveAll(pending);
        log.info("outbox published {} of {}", sent, pending.size());
        return sent;
    }
}
