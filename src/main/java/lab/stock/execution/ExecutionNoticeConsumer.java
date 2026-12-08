package lab.stock.execution;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Kafka 에서 체결 번호를 받아 매수자·매도자에게 통보를 하나씩 만든다.
@Component
public class ExecutionNoticeConsumer {

    private final ExecutionRepository executions;
    private final ExecutionNoticeRepository notices;

    public ExecutionNoticeConsumer(ExecutionRepository executions, ExecutionNoticeRepository notices) {
        this.executions = executions;
        this.notices = notices;
    }

    @KafkaListener(topics = TradeExecutedPublisher.TOPIC)
    @Transactional
    public void onMessage(String executionId) {
        Long id = Long.valueOf(executionId);
        // Kafka 는 같은 메시지를 두 번 줄 수 있어서, 이미 만든 통보면 건너뛴다
        if (notices.existsByExecutionId(id)) {
            return;
        }
        Execution e = executions.findById(id).orElseThrow();
        String what = e.getSymbol() + " " + e.getQuantity() + "주 @ " + e.getPrice() + "원";
        notices.save(new ExecutionNotice(e.getBuyAccountId(), id, "매수 체결 " + what));
        notices.save(new ExecutionNotice(e.getSellAccountId(), id, "매도 체결 " + what));
    }
}
