package lab.stock.settlement;

import java.time.LocalDate;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// 실제로는 매일 장 끝나고 배치로 돌 일. 여기서는 날짜를 넣어서 직접 돌린다.
@RestController
public class SettlementController {

    private final SettlementService service;

    public SettlementController(SettlementService service) {
        this.service = service;
    }

    @PostMapping("/settlements/run")
    public SettlementService.Result run(@RequestParam LocalDate date) {
        return service.run(date);
    }
}
