package lab.stock.account;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface HoldingRepository extends JpaRepository<Holding, Long> {

    List<Holding> findByAccountIdOrderBySymbolAsc(Long accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from Holding h where h.accountId = :accountId and h.symbol = :symbol")
    Optional<Holding> findForUpdate(Long accountId, String symbol);
}
