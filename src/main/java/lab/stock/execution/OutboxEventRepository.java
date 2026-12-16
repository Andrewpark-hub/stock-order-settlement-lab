package lab.stock.execution;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findTop100ByPublishedFalseOrderByIdAsc();

    Optional<OutboxEvent> findByExecutionId(Long executionId);
}
