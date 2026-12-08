package lab.stock.account;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lab.stock.audit.AuditLogger;
import lab.stock.stock.StockRepository;
import lab.stock.web.ApiException;

@Service
public class AccountService {

    private final AccountRepository accounts;
    private final HoldingRepository holdings;
    private final StockRepository stocks;
    private final AuditLogger audit;

    public AccountService(AccountRepository accounts, HoldingRepository holdings,
                          StockRepository stocks, AuditLogger audit) {
        this.accounts = accounts;
        this.holdings = holdings;
        this.stocks = stocks;
        this.audit = audit;
    }

    @Transactional
    public Account open(String ownerName) {
        Account account = accounts.save(new Account(ownerName));
        audit.log(account.getId(), "ACCOUNT_OPENED", "owner=" + ownerName);
        return account;
    }

    @Transactional
    public Account deposit(Long accountId, long amount) {
        Account account = accounts.findForUpdate(accountId)
                .orElseThrow(() -> ApiException.notFound("account not found"));
        account.deposit(amount);
        audit.log(accountId, "CASH_DEPOSITED", "amount=" + amount);
        return account;
    }

    // 다른 증권사에서 주식을 옮겨 오는 입고. 테스트에서 매도할 주식을 만들 때 쓴다.
    @Transactional
    public Holding transferIn(Long accountId, String symbol, long quantity) {
        if (!accounts.existsById(accountId)) {
            throw ApiException.notFound("account not found");
        }
        if (!stocks.existsById(symbol)) {
            throw ApiException.notFound("stock not found");
        }
        Holding holding = lockHolding(accountId, symbol);
        holding.add(quantity);
        audit.log(accountId, "STOCK_TRANSFERRED_IN", symbol + " qty=" + quantity);
        return holding;
    }

    // 보유 행이 없으면 만들고 잠근다
    @Transactional
    public Holding lockHolding(Long accountId, String symbol) {
        return holdings.findForUpdate(accountId, symbol)
                .orElseGet(() -> holdings.saveAndFlush(new Holding(accountId, symbol)));
    }

    public Account get(Long accountId) {
        return accounts.findById(accountId).orElseThrow(() -> ApiException.notFound("account not found"));
    }

    public List<Holding> holdingsOf(Long accountId) {
        return holdings.findByAccountIdOrderBySymbolAsc(accountId);
    }
}
