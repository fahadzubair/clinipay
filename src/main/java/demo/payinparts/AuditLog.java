package demo.payinparts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** A history of what happened. Never put names or card details in a message. */
@Component
public class AuditLog {
    private final JdbcClient db;
    private final DemoCalendar calendar;

    public AuditLog(JdbcClient db, DemoCalendar calendar) {
        this.db = db;
        this.calendar = calendar;
    }

    public void record(String kind, String message) {
        db.sql("INSERT INTO audit_event (happened_on, kind, message) VALUES (?, ?, ?)")
                .params(calendar.today(), kind, message)
                .update();
    }
}
