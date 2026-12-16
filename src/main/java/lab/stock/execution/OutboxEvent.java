package lab.stock.execution;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 체결 트랜잭션과 같은 DB 트랜잭션에 저장하는 아웃박스 행.
// 커밋 직후 서버가 죽어도 published=false 로 남아서 재전송할 수 있다.
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long executionId;
    private String symbol;
    private long price;
    private boolean published;
    private Instant createdAt;
    private Instant publishedAt;

    protected OutboxEvent() {
    }

    public OutboxEvent(Long executionId, String symbol, long price) {
        this.executionId = executionId;
        this.symbol = symbol;
        this.price = price;
        this.published = false;
        this.createdAt = Instant.now();
    }

    public void markPublished() {
        this.published = true;
        this.publishedAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getExecutionId() { return executionId; }
    public String getSymbol() { return symbol; }
    public long getPrice() { return price; }
    public boolean isPublished() { return published; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
}
