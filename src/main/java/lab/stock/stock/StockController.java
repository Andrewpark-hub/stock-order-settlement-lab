package lab.stock.stock;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lab.stock.order.OrderRepository;
import lab.stock.order.OrderSide;
import lab.stock.web.ApiException;

@RestController
public class StockController {

    public record RegisterRequest(@NotBlank String symbol, @NotBlank String name) {}

    private final StockRepository stocks;
    private final OrderRepository orders;
    private final StringRedisTemplate redis;

    public StockController(StockRepository stocks, OrderRepository orders, StringRedisTemplate redis) {
        this.stocks = stocks;
        this.orders = orders;
        this.redis = redis;
    }

    @PostMapping("/stocks")
    @ResponseStatus(HttpStatus.CREATED)
    public Stock register(@Valid @RequestBody RegisterRequest req) {
        if (stocks.existsById(req.symbol())) {
            throw ApiException.badRequest("stock already exists");
        }
        return stocks.save(new Stock(req.symbol(), req.name()));
    }

    // 호가창: 가격별 남은 수량 합계 + Redis 에 있는 현재가(마지막 체결가)
    @GetMapping("/stocks/{symbol}/orderbook")
    public Map<String, Object> orderbook(@PathVariable String symbol) {
        if (!stocks.existsById(symbol)) {
            throw ApiException.notFound("stock not found");
        }
        String last = redis.opsForValue().get("price:" + symbol);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("symbol", symbol);
        body.put("lastPrice", last == null ? null : Long.parseLong(last));
        body.put("asks", levels(orders.priceLevels(symbol, OrderSide.SELL)));
        body.put("bids", levels(orders.priceLevels(symbol, OrderSide.BUY)));
        return body;
    }

    private List<Map<String, Long>> levels(List<Object[]> rows) {
        return rows.stream()
                .map(r -> Map.of("price", (Long) r[0], "quantity", (Long) r[1]))
                .toList();
    }
}
