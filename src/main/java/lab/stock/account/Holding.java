package lab.stock.account;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "holdings", uniqueConstraints = @UniqueConstraint(columnNames = {"accountId", "symbol"}))
public class Holding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long accountId;
    private String symbol;

    // 결제까지 끝난 보유 수량
    private long quantity;

    // 그중 매도 주문에 걸려 있거나, 팔렸는데 아직 결제 안 된 수량
    private long quantityOnHold;

    protected Holding() {
    }

    public Holding(Long accountId, String symbol) {
        this.accountId = accountId;
        this.symbol = symbol;
    }

    // 매도 가능 수량
    public long availableQuantity() {
        return quantity - quantityOnHold;
    }

    public void add(long qty) {
        quantity += qty;
    }

    public void hold(long qty) {
        if (qty > availableQuantity()) {
            throw new IllegalStateException("not enough shares");
        }
        quantityOnHold += qty;
    }

    public void release(long qty) {
        quantityOnHold -= qty;
    }

    public void deliverFromHold(long qty) {
        quantityOnHold -= qty;
        quantity -= qty;
    }

    public Long getId() { return id; }
    public Long getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public long getQuantity() { return quantity; }
    public long getQuantityOnHold() { return quantityOnHold; }
}
