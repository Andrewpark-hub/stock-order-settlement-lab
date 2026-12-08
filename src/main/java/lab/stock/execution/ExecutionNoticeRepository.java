package lab.stock.execution;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionNoticeRepository extends JpaRepository<ExecutionNotice, Long> {

    List<ExecutionNotice> findByAccountIdOrderByIdAsc(Long accountId);

    boolean existsByExecutionId(Long executionId);
}
