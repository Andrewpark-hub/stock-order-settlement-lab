package lab.stock.settlement;

import java.time.DayOfWeek;
import java.time.LocalDate;

// 영업일 계산. 주말만 건너뛰고 공휴일은 모른다.
public class BusinessDays {

    public static LocalDate plus(LocalDate date, int days) {
        LocalDate d = date;
        int added = 0;
        while (added < days) {
            d = d.plusDays(1);
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                added++;
            }
        }
        return d;
    }
}
