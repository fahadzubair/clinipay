package demo.payinparts;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Collects payments that are due.
 *
 * <p>The rule that matters: when the gateway gives no answer, the payment is put on hold and looked up. It is never
 * simply tried again, and any later attempt reuses the same charge key.
 */
@Service
public class ChargeService {
    static final int MAX_DECLINES = 3;
    static final int RETRY_AFTER_DAYS = 3;
    static final Duration STUCK_AFTER = Duration.ofMinutes(5);

    private static final Logger log = LoggerFactory.getLogger(ChargeService.class);

    private record Due(long amountCents, UUID chargeKey, String cardToken) {}

    private record Unclear(long id, UUID chargeKey) {}

    private final JdbcClient db;
    private final PaymentGateway gateway;
    private final DemoCalendar calendar;
    private final AuditLog audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ChargeService(
            JdbcClient db,
            PaymentGateway gateway,
            DemoCalendar calendar,
            AuditLog audit,
            Clock clock,
            TransactionTemplate tx) {
        this.db = db;
        this.gateway = gateway;
        this.calendar = calendar;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
    }

    public void collectDuePayments() {
        List<Long> ids = db.sql("SELECT id FROM installment WHERE status = 'SCHEDULED' AND due_on <= ? ORDER BY due_on, id")
                .param(calendar.today())
                .query(Long.class)
                .list();
        ids.forEach(this::collect);
    }

    private void collect(long id) {
        // Only one worker can win this update, so two runs at once cannot both charge the payment.
        int won = db.sql("UPDATE installment SET status = 'CHARGING', claimed_at = ? WHERE id = ? AND status = 'SCHEDULED'")
                .params(now(), id)
                .update();
        if (won == 0) {
            return;
        }
        Due due = db.sql("""
                SELECT i.amount_cents, i.charge_key, p.card_token
                FROM installment i JOIN payment_plan p ON p.id = i.plan_id WHERE i.id = ?""")
                .param(id)
                .query(Due.class)
                .single();
        try {
            // Called outside any database transaction: the gateway can be slow.
            switch (gateway.charge(due.chargeKey(), due.cardToken(), due.amountCents())) {
                case PaymentGateway.ChargeResult.Approved approved -> markPaid(id, approved.receipt(), "Paid");
                case PaymentGateway.ChargeResult.Declined declined -> markDeclined(id, declined.reason());
            }
        } catch (RuntimeException e) {
            // Any surprise here is as unclear as no answer, and must not stop the other payments.
            log.warn("Payment {} put on hold", id, e);
            hold(id);
        }
    }

    /** Asks the gateway what really happened to every payment without a clear answer. */
    public void checkUnclearPayments() {
        // CHARGING for too long means the app stopped halfway, which is just as unclear as a lost connection.
        List<Unclear> unclear = db.sql("""
                SELECT id, charge_key FROM installment
                WHERE status = 'CHECKING' OR (status = 'CHARGING' AND claimed_at < ?) ORDER BY id""")
                .param(now().minus(STUCK_AFTER))
                .query(Unclear.class)
                .list();
        for (Unclear payment : unclear) {
            Optional<String> receipt = gateway.findReceipt(payment.chargeKey());
            if (receipt.isPresent()) {
                markPaid(payment.id(), receipt.get(), "Checked: the card had been charged, so it was not charged again");
            } else {
                release(payment.id());
            }
        }
    }

    private void markPaid(long id, String receipt, String message) {
        tx.executeWithoutResult(s -> {
            int changed = db.sql("""
                    UPDATE installment SET status = 'PAID', receipt = ?
                    WHERE id = ? AND status IN ('CHARGING', 'CHECKING')""")
                    .params(receipt, id)
                    .update();
            if (changed == 0) {
                return;
            }
            // Saved together with the payment, so the clinic's update cannot be lost.
            db.sql("INSERT INTO clinic_update (installment_id, amount_cents) SELECT id, amount_cents FROM installment WHERE id = ?")
                    .param(id)
                    .update();
            db.sql("""
                    UPDATE payment_plan SET status = 'COMPLETE'
                    WHERE id = (SELECT plan_id FROM installment WHERE id = ?)
                      AND NOT EXISTS (SELECT 1 FROM installment i WHERE i.plan_id = payment_plan.id AND i.status <> 'PAID')""")
                    .param(id)
                    .update();
            audit.record("PAID", "Payment " + id + ": " + message + " (" + receipt + ")");
        });
    }

    private void markDeclined(long id, String reason) {
        tx.executeWithoutResult(s -> {
            // A decline is a clear "no", so the next try is a new charge and gets a new key.
            int changed = db.sql("""
                    UPDATE installment SET declines = declines + 1, charge_key = ?, due_on = ?,
                      status = CASE WHEN declines + 1 >= ? THEN 'NEEDS_ATTENTION' ELSE 'SCHEDULED' END
                    WHERE id = ? AND status = 'CHARGING'""")
                    .params(UUID.randomUUID(), calendar.today().plusDays(RETRY_AFTER_DAYS), MAX_DECLINES, id)
                    .update();
            if (changed == 1) {
                audit.record("DECLINED", "Payment " + id + ": " + reason);
            }
        });
    }

    private void hold(long id) {
        tx.executeWithoutResult(s -> {
            int changed = db.sql("UPDATE installment SET status = 'CHECKING' WHERE id = ? AND status = 'CHARGING'")
                    .param(id)
                    .update();
            if (changed == 1) {
                audit.record("ON HOLD", "Payment " + id + ": no answer from the gateway, so it will be checked first");
            }
        });
    }

    private void release(long id) {
        tx.executeWithoutResult(s -> {
            int changed = db.sql("""
                    UPDATE installment SET status = 'SCHEDULED'
                    WHERE id = ? AND status IN ('CHARGING', 'CHECKING')""")
                    .param(id)
                    .update();
            if (changed == 1) {
                audit.record("SAFE TO RETRY", "Payment " + id + ": checked, no money was taken");
            }
        });
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
    }
}
