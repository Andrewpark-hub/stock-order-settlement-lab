package lab.stock.execution;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// 체결 통보를 보내는 스레드. 하나만 둬서 체결된 순서대로 보낸다.
// 큐에 쌓인 채로 서버가 죽어도 아웃박스 행이 DB 에 남아 있어서 publishPending 이 다시 보낸다.
@Configuration
@EnableAsync
public class OutboxConfig {

    public static final String EXECUTOR = "outboxExecutor";

    @Bean(name = EXECUTOR)
    ThreadPoolTaskExecutor outboxExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setThreadNamePrefix("outbox-");
        return executor;
    }
}
