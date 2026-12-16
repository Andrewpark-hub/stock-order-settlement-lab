package lab.stock;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class StockOrderApplication {

    public static void main(String[] args) {
        SpringApplication.run(StockOrderApplication.class, args);
    }

    // 매매일(T)을 정할 때 쓰는 시계. 테스트에서는 날짜를 고정한 시계로 바꾼다.
    @Bean
    Clock clock(@Value("${app.zone}") String zone) {
        return Clock.system(ZoneId.of(zone));
    }
}
