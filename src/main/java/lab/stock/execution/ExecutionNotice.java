package lab.stock.execution;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 체결 통보. 실제 증권사라면 앱 푸시나 문자로 나갈 내용을 여기서는 테이블에 쌓는다.
@Entity
@Table(name = "execution_notices")
public class ExecutionNotice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long accountId;
    private Long executionId;
    private String message;
    private Instant createdAt;

    protected ExecutionNotice() {
    }

    public ExecutionNotice(Long accountId, Long executionId, String message) {
        this.accountId = accountId;
        this.executionId = executionId;
        this.message = message;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getAccountId() { return accountId; }
    public Long getExecutionId() { return executionId; }
    public String getMessage() { return message; }
    public Instant getCreatedAt() { return createdAt; }
}
