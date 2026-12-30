package demo.payinparts;

import java.time.Clock;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/** Today's date, which the demo can move forward so nobody waits a month. */
@Component
public class DemoCalendar {
    private final Clock clock;
    private LocalDate today;

    public DemoCalendar(Clock clock) {
        this.clock = clock;
        reset();
    }

    public synchronized LocalDate today() {
        return today;
    }

    public synchronized void skipDays(int days) {
        today = today.plusDays(days);
    }

    public synchronized void skipMonth() {
        today = today.plusMonths(1);
    }

    synchronized void reset() {
        today = LocalDate.now(clock);
    }
}
