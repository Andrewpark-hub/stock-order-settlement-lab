package lab.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import lab.stock.execution.Execution;
import lab.stock.execution.ExecutionNoticeRepository;
import lab.stock.execution.ExecutionRepository;
import lab.stock.execution.OutboxEvent;
import lab.stock.execution.OutboxEventRepository;
import lab.stock.execution.TradeExecutedPublisher;

// 서버를 두 대 띄우면 같은 체결 통보가 Kafka 로 두 번 나간다. 아직 고치지 않았고, 지금 그렇다는 것만 보여 준다.
// 서버 두 대 대신 스레드 두 개가 publishPending 을 동시에 부른다.
// 전송기는 메모리에 들고 있는 상태가 없고 트랜잭션과 DB 커넥션도 따로 쓰니까, DB 가 보기에는 서버 두 대와 같다.
@SpringBootTest
@Import(TestInfra.class)
class DuplicateNoticeTest {

    // 2초마다 도는 재전송이 끼어들면 몇 번 보냈는지 셀 수 없어서 스케줄러를 가짜로 바꿔 꺼 둔다
    @MockitoBean
    TaskScheduler scheduler;

    @Autowired
    TradeExecutedPublisher publisher;

    @Autowired
    OutboxEventRepository outbox;

    @Autowired
    ExecutionRepository executions;

    @Autowired
    ExecutionNoticeRepository notices;

    @Autowired
    ConsumerFactory<?, ?> consumerFactory;

    @Test
    void twoServersPublishAtOnce_sendSameNoticeTwice() throws Exception {
        int rounds = 100;   // 한 번에 안 나간 통보 1건을 두고 둘이 동시에 보낸다
        ExecutorService servers = Executors.newFixedThreadPool(2);
        CyclicBarrier start = new CyclicBarrier(2);
        Callable<Integer> server = () -> {
            start.await();
            return publisher.publishPending();
        };

        int duplicated = 0;
        int sent = 0;
        for (int r = 0; r < rounds; r++) {
            Execution e = executions.save(new Execution("DUP", 1L, 2L, 1L, 2L, 70_000, 1,
                    LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 10)));
            outbox.save(new OutboxEvent(e.getId(), "DUP", 70_000));

            Future<Integer> a = servers.submit(server);
            Future<Integer> b = servers.submit(server);
            int sentThisRound = a.get() + b.get();
            sent += sentThisRound;
            if (sentThisRound == 2) {
                duplicated++;
            }
        }
        servers.shutdown();

        System.out.println("같은 통보가 두 번 나간 횟수: " + rounds + "번 중 " + duplicated + "번");
        assertThat(duplicated).isGreaterThan(0);
        assertThat(sent).isEqualTo(rounds + duplicated);

        // 전송기가 센 숫자만 믿지 않고 Kafka 토픽에 실제로 쌓인 메시지 수도 본다
        TopicPartition topic = new TopicPartition(TradeExecutedPublisher.TOPIC, 0);
        try (Consumer<?, ?> kafka = consumerFactory.createConsumer()) {
            long messages = kafka.endOffsets(Set.of(topic)).get(topic);
            assertThat(messages).isEqualTo(sent);

            // 컨슈머가 다 읽을 때까지 기다린다. 이미 만든 통보는 건너뛰니까 체결마다 매수자 1개, 매도자 1개만 남는다
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    assertThat(kafka.committed(Set.of(topic)).get(topic).offset()).isEqualTo(messages));
        }
        assertThat(notices.count()).isEqualTo(rounds * 2);
    }
}
