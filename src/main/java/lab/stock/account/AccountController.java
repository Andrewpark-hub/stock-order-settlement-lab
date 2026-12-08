package lab.stock.account;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lab.stock.audit.AuditLog;
import lab.stock.audit.AuditLogRepository;

@RestController
public class AccountController {

    public record OpenRequest(@NotBlank String ownerName) {}
    public record DepositRequest(@Positive long amount) {}
    public record TransferInRequest(@NotBlank String symbol, @Positive long quantity) {}

    private final AccountService service;
    private final AuditLogRepository auditLogs;

    public AccountController(AccountService service, AuditLogRepository auditLogs) {
        this.service = service;
        this.auditLogs = auditLogs;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> open(@Valid @RequestBody OpenRequest req) {
        return view(service.open(req.ownerName()));
    }

    @PostMapping("/accounts/{id}/deposits")
    public Map<String, Object> deposit(@PathVariable Long id, @Valid @RequestBody DepositRequest req) {
        return view(service.deposit(id, req.amount()));
    }

    @PostMapping("/accounts/{id}/transfers-in")
    public Holding transferIn(@PathVariable Long id, @Valid @RequestBody TransferInRequest req) {
        return service.transferIn(id, req.symbol(), req.quantity());
    }

    @GetMapping("/accounts/{id}")
    public Map<String, Object> get(@PathVariable Long id) {
        Map<String, Object> body = view(service.get(id));
        body.put("holdings", service.holdingsOf(id));
        return body;
    }

    @GetMapping("/accounts/{id}/audit-logs")
    public List<AuditLog> auditLogs(@PathVariable Long id) {
        service.get(id);
        return auditLogs.findByAccountIdOrderByIdAsc(id);
    }

    private Map<String, Object> view(Account a) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("id", a.getId());
        body.put("ownerName", a.getOwnerName());
        body.put("cash", a.getCash());
        body.put("cashOnHold", a.getCashOnHold());
        body.put("availableCash", a.availableCash());
        return body;
    }
}
