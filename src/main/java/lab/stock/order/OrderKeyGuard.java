package lab.stock.order;

import java.time.Duration;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 같은 주문이 두 번 들어오는 것 막기.
// 앱이 응답을 못 받고 다시 보내면 같은 주문키(X-Order-Key)로 온다. 10분 동안 같은 키는 한 번만 받는다.
@Component
public class OrderKeyGuard {

    private static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;

    public OrderKeyGuard(StringRedisTemplate redis) {
        this.redis = redis;
    }

    // 처음 보는 키면 true
    public boolean tryUse(String orderKey) {
        Boolean ok = redis.opsForValue().setIfAbsent("order-key:" + orderKey, "used", TTL);
        return Boolean.TRUE.equals(ok);
    }

    // 주문이 거절되면 키를 풀어서, 고쳐서 다시 보낼 수 있게 한다
    public void free(String orderKey) {
        redis.delete("order-key:" + orderKey);
    }
}
