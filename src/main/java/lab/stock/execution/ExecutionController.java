package lab.stock.execution;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ExecutionController {

    private final ExecutionRepository executions;
    private final ExecutionNoticeRepository notices;

    public ExecutionController(ExecutionRepository executions, ExecutionNoticeRepository notices) {
        this.executions = executions;
        this.notices = notices;
    }

    @GetMapping("/accounts/{id}/executions")
    public List<Execution> executions(@PathVariable Long id) {
        return executions.findByAccount(id);
    }

    @GetMapping("/accounts/{id}/notices")
    public List<ExecutionNotice> notices(@PathVariable Long id) {
        return notices.findByAccountIdOrderByIdAsc(id);
    }
}
