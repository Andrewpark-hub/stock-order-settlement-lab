package lab.stock.audit;

import org.springframework.stereotype.Component;

// 감사 로그는 업무 처리와 같은 트랜잭션 안에서 쓴다.
// 주문이 롤백되면 로그도 같이 롤백돼서 "로그는 있는데 주문은 없는" 상태가 안 생긴다.
@Component
public class AuditLogger {

    private final AuditLogRepository repository;

    public AuditLogger(AuditLogRepository repository) {
        this.repository = repository;
    }

    public void log(Long accountId, String action, String detail) {
        repository.save(new AuditLog(accountId, action, detail));
    }
}
