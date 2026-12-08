package lab.stock.execution;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 체결 한 건. 매수 주문 하나와 매도 주문 하나가 어떤 가격에 몇 주 맞았는지.
@Entity
@Table(name = "executions")
public class Execution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String symbol;
    private Long buyOrderId;
    private Long sellOrderId;
    private Long buyAccountId;
    private Long sellAccountId;
    private long price;
    private long quantity;
    private Instant executedAt;

    // T: 매매일, T+2: 결제일 (주말은 건너뜀)
    private LocalDate tradeDate;
    private LocalDate settlementDate;
    private boolean settled;

    protected Execution() {
    }

    public Execution(String symbol, Long buyOrderId, Long sellOrderId, Long buyAccountId, Long sellAccountId,
                     long price, long quantity, LocalDate tradeDate, LocalDate settlementDate) {
        this.symbol = symbol;
        this.buyOrderId = buyOrderId;
        this.sellOrderId = sellOrderId;
        this.buyAccountId = buyAccountId;
        this.sellAccountId = sellAccountId;
        this.price = price;
        this.quantity = quantity;
        this.tradeDate = tradeDate;
        this.settlementDate = settlementDate;
        this.executedAt = Instant.now();
    }

    public long amount() {
        return price * quantity;
    }

    public void markSettled() {
        this.settled = true;
    }

    public Long getId() { return id; }
    public String getSymbol() { return symbol; }
    public Long getBuyOrderId() { return buyOrderId; }
    public Long getSellOrderId() { return sellOrderId; }
    public Long getBuyAccountId() { return buyAccountId; }
    public Long getSellAccountId() { return sellAccountId; }
    public long getPrice() { return price; }
    public long getQuantity() { return quantity; }
    public Instant getExecutedAt() { return executedAt; }
    public LocalDate getTradeDate() { return tradeDate; }
    public LocalDate getSettlementDate() { return settlementDate; }
    public boolean isSettled() { return settled; }
}
