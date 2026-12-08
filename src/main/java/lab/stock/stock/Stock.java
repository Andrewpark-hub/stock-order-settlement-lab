package lab.stock.stock;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

// 종목. 매칭할 때 이 행을 잠가서 같은 종목 주문이 한 번에 하나씩만 매칭되게 한다.
@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    private String symbol;

    private String name;

    protected Stock() {
    }

    public Stock(String symbol, String name) {
        this.symbol = symbol;
        this.name = name;
    }

    public String getSymbol() { return symbol; }
    public String getName() { return name; }
}
