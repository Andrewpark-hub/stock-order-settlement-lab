package lab.stock.execution;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ExecutionRepository extends JpaRepository<Execution, Long> {

    List<Execution> findBySettledFalseAndSettlementDateLessThanEqualOrderByIdAsc(LocalDate date);

    @Query("select e from Execution e where e.buyAccountId = :accountId or e.sellAccountId = :accountId order by e.id asc")
    List<Execution> findByAccount(Long accountId);
}
