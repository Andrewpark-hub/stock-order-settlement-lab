package lab.stock.order;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 지정가 주문만 받는다. 시장가 주문은 없다.
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long accountId;
    private String symbol;

    @Enumerated(EnumType.STRING)
    private OrderSide side;

    private long price;
    private long quantity;
    private long filledQuantity;

    @Enumerated(EnumType.STRING)
    private OrderStatus status;

    // 시간 우선 순서. 가격을 정정하면 새로 받는다.
    private Instant priorityAt;
    private Instant createdAt;

    protected Order() {
    }

    public Order(Long accountId, String symbol, OrderSide side, long price, long quantity) {
        this.accountId = accountId;
        this.symbol = symbol;
        this.side = side;
        this.price = price;
        this.quantity = quantity;
        this.status = OrderStatus.OPEN;
        this.createdAt = Instant.now();
        this.priorityAt = createdAt;
    }

    public long remaining() {
        return quantity - filledQuantity;
    }

    public void fill(long qty) {
        filledQuantity += qty;
        status = remaining() == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    public void cancel() {
        status = OrderStatus.CANCELLED;
    }

    public void changePrice(long newPrice) {
        this.price = newPrice;
        this.priorityAt = Instant.now();
    }

    public void changeQuantity(long newQuantity) {
        this.quantity = newQuantity;
    }

    public Long getId() { return id; }
    public Long getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public OrderSide getSide() { return side; }
    public long getPrice() { return price; }
    public long getQuantity() { return quantity; }
    public long getFilledQuantity() { return filledQuantity; }
    public OrderStatus getStatus() { return status; }
    public Instant getPriorityAt() { return priorityAt; }
    public Instant getCreatedAt() { return createdAt; }
}
