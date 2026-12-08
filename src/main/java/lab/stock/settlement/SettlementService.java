package lab.stock.settlement;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lab.stock.account.AccountRepository;
import lab.stock.account.AccountService;
import lab.stock.audit.AuditLogger;
import lab.stock.execution.Execution;
import lab.stock.execution.ExecutionRepository;

// T+2 결제. 체결 때는 돈과 주식을 묶어 두기만 하고, 결제일에 이걸 돌려야 실제로 주인이 바뀐다.
@Service
public class SettlementService {

    public record Result(LocalDate date, int settledCount, long settledAmount) {}

    private final ExecutionRepository executions;
    private final AccountRepository accounts;
    private final AccountService accountService;
    private final AuditLogger audit;

    public SettlementService(ExecutionRepository executions, AccountRepository accounts,
                             AccountService accountService, AuditLogger audit) {
        this.executions = executions;
        this.accounts = accounts;
        this.accountService = accountService;
        this.audit = audit;
    }

    // date 까지 결제일이 된 체결을 전부 결제한다. 두 번 돌려도 이미 결제한 건 다시 안 한다.
    @Transactional
    public Result run(LocalDate date) {
        List<Execution> due = executions.findBySettledFalseAndSettlementDateLessThanEqualOrderByIdAsc(date);
        long total = 0;
        for (Execution e : due) {
            long amount = e.amount();

            // 매수자: 묶어 둔 돈이 나가고 주식이 들어온다
            accounts.findForUpdate(e.getBuyAccountId()).orElseThrow().payFromHold(amount);
            accountService.lockHolding(e.getBuyAccountId(), e.getSymbol()).add(e.getQuantity());

            // 매도자: 묶어 둔 주식이 나가고 돈이 들어온다
            accountService.lockHolding(e.getSellAccountId(), e.getSymbol()).deliverFromHold(e.getQuantity());
            accounts.findForUpdate(e.getSellAccountId()).orElseThrow().deposit(amount);

            e.markSettled();
            String detail = "execution=" + e.getId() + " " + e.getSymbol() + " " + e.getQuantity()
                    + "@" + e.getPrice() + " amount=" + amount;
            audit.log(e.getBuyAccountId(), "SETTLED", "BUY " + detail);
            audit.log(e.getSellAccountId(), "SETTLED", "SELL " + detail);
            total += amount;
        }
        return new Result(date, due.size(), total);
    }
}
