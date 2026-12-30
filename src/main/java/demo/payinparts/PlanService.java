package demo.payinparts;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlanService {
    public static final int MIN_PAYMENTS = 2;
    public static final int MAX_PAYMENTS = 12;
    private static final Pattern TOKEN = Pattern.compile("tok_[a-z0-9_]{3,60}");

    public record Slice(int position, long amountCents, LocalDate dueOn) {}

    private final JdbcClient db;
    private final DemoCalendar calendar;
    private final AuditLog audit;

    public PlanService(JdbcClient db, DemoCalendar calendar, AuditLog audit) {
        this.db = db;
        this.calendar = calendar;
        this.audit = audit;
    }

    /** Splits a bill to the exact cent. Any leftover cents go on the earliest payments. */
    public static List<Slice> split(long totalCents, int payments, LocalDate firstDue) {
        if (payments < MIN_PAYMENTS || payments > MAX_PAYMENTS) {
            throw new IllegalArgumentException("Choose between 2 and 12 payments");
        }
        if (totalCents < payments) {
            throw new IllegalArgumentException("The bill is too small to split");
        }
        long base = totalCents / payments;
        long leftover = totalCents % payments;
        List<Slice> slices = new ArrayList<>();
        for (int i = 0; i < payments; i++) {
            slices.add(new Slice(i + 1, base + (i < leftover ? 1 : 0), firstDue.plusMonths(i)));
        }
        return slices;
    }

    public List<Slice> preview(long clinicId, long billId, int payments) {
        return split(billTotal(clinicId, billId), payments, calendar.today());
    }

    @Transactional
    public void create(long clinicId, String who, long billId, int payments, String cardToken) {
        if (cardToken == null || !TOKEN.matcher(cardToken).matches()) {
            throw new IllegalArgumentException("Send a card token, never a card number");
        }
        List<Slice> slices = preview(clinicId, billId, payments);
        try {
            db.sql("INSERT INTO payment_plan (bill_id, card_token, status) VALUES (?, ?, 'ACTIVE')")
                    .params(billId, cardToken)
                    .update();
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("This bill already has a payment plan");
        }
        long planId = db.sql("SELECT id FROM payment_plan WHERE bill_id = ?").param(billId).query(Long.class).single();
        for (Slice slice : slices) {
            db.sql("""
                    INSERT INTO installment (plan_id, position, amount_cents, due_on, status, charge_key)
                    VALUES (?, ?, ?, ?, 'SCHEDULED', ?)""")
                    .params(planId, slice.position(), slice.amountCents(), slice.dueOn(), UUID.randomUUID())
                    .update();
        }
        audit.record(clinicId, who, "PLAN", "Bill " + billId + " split into " + payments + " payments");
    }

    private long billTotal(long clinicId, long billId) {
        return db.sql("SELECT total_cents FROM bill WHERE id = ? AND clinic_id = ?")
                .params(billId, clinicId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Bill not found"));
    }
}
