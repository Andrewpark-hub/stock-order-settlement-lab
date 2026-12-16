package lab.stock.execution;

import java.util.List;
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
    @Async(OutboxConfig.EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onTrade(TradeExecuted event) {
        outbox.findById(event.outboxId()).ifPresent(this::tryPublish);
    }

    @Scheduled(fixedDelay = 2000)
    public int publishPending() {
        List<OutboxEvent> pending = outbox.findTop100ByPublishedFalseOrderByIdAsc();
        int sent = 0;
        for (OutboxEvent row : pending) {
            if (tryPublish(row)) {
                sent++;
            }
        }
        return sent;
    }

    private boolean tryPublish(OutboxEvent row) {
        if (row.isPublished()) {
            return false;
        }
        try {
            // 현재가 = 마지막 체결가
            redis.opsForValue().set("price:" + row.getSymbol(), String.valueOf(row.getPrice()));
            // 키를 종목 코드로 주면 같은 종목 체결은 같은 파티션에 순서대로 쌓인다
            kafka.send(TOPIC, row.getSymbol(), String.valueOf(row.getExecutionId())).get(5, TimeUnit.SECONDS);
            row.markPublished();
            outbox.save(row);
            log.info("trade {} published ({} @ {})", row.getExecutionId(), row.getSymbol(), row.getPrice());
            return true;
        } catch (Exception ex) {
            log.warn("outbox {} publish failed, will retry: {}", row.getId(), ex.getMessage());
            return false;
        }
    }
}
