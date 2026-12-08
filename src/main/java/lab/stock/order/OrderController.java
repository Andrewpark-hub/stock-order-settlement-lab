package lab.stock.order;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lab.stock.web.ApiException;

@RestController
public class OrderController {

    public record PlaceRequest(@NotNull Long accountId, @NotBlank String symbol, @NotNull OrderSide side,
                               @Positive long price, @Positive long quantity) {}

    public record ModifyRequest(@Positive long price, @Positive long quantity) {}

    private final OrderService service;
    private final OrderKeyGuard keyGuard;

    public OrderController(OrderService service, OrderKeyGuard keyGuard) {
        this.service = service;
        this.keyGuard = keyGuard;
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public Order place(@Valid @RequestBody PlaceRequest req,
                       @RequestHeader(value = "X-Order-Key", required = false) String orderKey) {
        if (orderKey != null && !keyGuard.tryUse(orderKey)) {
            throw ApiException.conflict("duplicate order key");
        }
        try {
            return service.place(req.accountId(), req.symbol(), req.side(), req.price(), req.quantity());
        } catch (RuntimeException e) {
            if (orderKey != null) {
                keyGuard.free(orderKey);
            }
            throw e;
        }
    }

    @PatchMapping("/orders/{id}")
    public Order modify(@PathVariable Long id, @Valid @RequestBody ModifyRequest req) {
        return service.modify(id, req.price(), req.quantity());
    }

    @DeleteMapping("/orders/{id}")
    public Order cancel(@PathVariable Long id) {
        return service.cancel(id);
    }

    @GetMapping("/orders/{id}")
    public Order get(@PathVariable Long id) {
        return service.get(id);
    }

    @GetMapping("/accounts/{id}/orders")
    public List<Order> ordersOf(@PathVariable Long id) {
        return service.ordersOf(id);
    }
}
