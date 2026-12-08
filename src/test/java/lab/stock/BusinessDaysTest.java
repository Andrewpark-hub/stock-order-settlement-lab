package lab.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import lab.stock.settlement.BusinessDays;

class BusinessDaysTest {

    @Test
    void tuesdayPlusTwo_isThursday() {
        assertThat(BusinessDays.plus(LocalDate.of(2026, 12, 8), 2)).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void fridayPlusTwo_skipsWeekend_isTuesday() {
        assertThat(BusinessDays.plus(LocalDate.of(2026, 12, 11), 2)).isEqualTo(LocalDate.of(2026, 12, 15));
    }
}
