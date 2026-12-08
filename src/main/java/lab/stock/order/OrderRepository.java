package lab.stock.order;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OrderRepository extends JpaRepository<Order, Long> {

    // 매수 주문이 들어왔을 때 맞춰 볼 매도 주문: 싼 것부터, 같은 가격이면 먼저 들어온 것부터
    @Query("""
            select o from Order o
            where o.symbol = :symbol and o.side = lab.stock.order.OrderSide.SELL
              and o.status in (lab.stock.order.OrderStatus.OPEN, lab.stock.order.OrderStatus.PARTIALLY_FILLED)
              and o.price <= :price
            order by o.price asc, o.priorityAt asc, o.id asc
            """)
    List<Order> findSellsToMatch(String symbol, long price);

    // 매도 주문이 들어왔을 때 맞춰 볼 매수 주문: 비싼 것부터, 같은 가격이면 먼저 들어온 것부터
    @Query("""
            select o from Order o
            where o.symbol = :symbol and o.side = lab.stock.order.OrderSide.BUY
              and o.status in (lab.stock.order.OrderStatus.OPEN, lab.stock.order.OrderStatus.PARTIALLY_FILLED)
              and o.price >= :price
            order by o.price desc, o.priorityAt asc, o.id asc
            """)
    List<Order> findBuysToMatch(String symbol, long price);

    @Query("""
            select o.price, sum(o.quantity - o.filledQuantity) from Order o
            where o.symbol = :symbol and o.side = :side
              and o.status in (lab.stock.order.OrderStatus.OPEN, lab.stock.order.OrderStatus.PARTIALLY_FILLED)
            group by o.price
            order by o.price desc
            """)
    List<Object[]> priceLevels(String symbol, OrderSide side);

    List<Order> findByAccountIdOrderByIdDesc(Long accountId);

    // 엔티티를 올리지 않고 종목 코드만 읽는다 (종목 잠금을 먼저 잡기 위해)
    @Query("select o.symbol from Order o where o.id = :id")
    Optional<String> findSymbolById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findForUpdate(Long id);
}
