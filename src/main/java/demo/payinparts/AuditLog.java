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

    public void record(long clinicId, String who, String kind, String message) {
        db.sql("INSERT INTO audit_event (clinic_id, who, happened_on, kind, message) VALUES (?, ?, ?, ?, ?)")
                .params(clinicId, who, calendar.today(), kind, message)
                .update();
    }

    /** Records something the app did by itself to one payment. */
    public void recordPayment(long installmentId, String kind, String message) {
        long clinicId = db.sql("""
                SELECT b.clinic_id FROM installment i
                JOIN payment_plan p ON p.id = i.plan_id JOIN bill b ON b.id = p.bill_id WHERE i.id = ?""")
                .param(installmentId)
                .query(Long.class)
                .single();
        record(clinicId, "app", kind, "Payment " + installmentId + ": " + message);
    }
}
