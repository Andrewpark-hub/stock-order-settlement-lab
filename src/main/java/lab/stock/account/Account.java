package lab.stock.account;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 금액은 원 단위 정수(long). 원화는 소수점이 없어서 BigDecimal 까지는 안 썼다.
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String ownerName;

    // 예수금 전체
    private long cash;

    // 그중 묶인 돈: 미체결 매수 주문 + 체결됐지만 아직 결제 안 된 매수 대금
    private long cashOnHold;

    private Instant createdAt;

    protected Account() {
    }

    public Account(String ownerName) {
        this.ownerName = ownerName;
        this.createdAt = Instant.now();
    }

    // 주문 가능 금액
    public long availableCash() {
        return cash - cashOnHold;
    }

    public void deposit(long amount) {
        cash += amount;
    }

    public void hold(long amount) {
        if (amount > availableCash()) {
            throw new IllegalStateException("not enough cash");
        }
        cashOnHold += amount;
    }

    public void release(long amount) {
        cashOnHold -= amount;
    }

    // 결제일에 묶어 둔 돈이 실제로 빠져나간다
    public void payFromHold(long amount) {
        cashOnHold -= amount;
        cash -= amount;
    }

    public Long getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public long getCash() { return cash; }
    public long getCashOnHold() { return cashOnHold; }
    public Instant getCreatedAt() { return createdAt; }
}
