package lab.stock.execution;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

// 주문 트랜잭션이 커밋된 다음에만 바깥(Redis, Kafka)으로 알린다.
// 커밋 전에 보내면, 롤백된 체결이 현재가나 체결 통보로 나가 버릴 수 있다.
@Component
public class TradeExecutedPublisher {

    public static final String TOPIC = "executions";

    private static final Logger log = LoggerFactory.getLogger(TradeExecutedPublisher.class);

    private final StringRedisTemplate redis;
    private final KafkaTemplate<String, String> kafka;

    public TradeExecutedPublisher(StringRedisTemplate redis, KafkaTemplate<String, String> kafka) {
        this.redis = redis;
        this.kafka = kafka;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTrade(TradeExecuted event) {
        // 현재가 = 마지막 체결가
        redis.opsForValue().set("price:" + event.symbol(), String.valueOf(event.price()));

        // 키를 종목 코드로 주면 같은 종목 체결은 같은 파티션에 순서대로 쌓인다
        kafka.send(TOPIC, event.symbol(), String.valueOf(event.executionId()));
        log.info("trade {} published ({} @ {})", event.executionId(), event.symbol(), event.price());
    }
}
