package demo.payinparts;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Secret links that let a patient open one bill without an account. */
@Service
public class PaymentLinks {
    static final int VALID_DAYS = 7;

    public record Target(long clinicId, long billId) {}

    private final SecureRandom random = new SecureRandom();
    private final JdbcClient db;
    private final DemoCalendar calendar;
    private final AuditLog audit;

    public PaymentLinks(JdbcClient db, DemoCalendar calendar, AuditLog audit) {
        this.db = db;
        this.calendar = calendar;
        this.audit = audit;
    }

    /** Makes a new link. Any earlier link for the bill stops working. */
    @Transactional
    public String create(long clinicId, String who, long billId) {
        // Locks the bill, so two people making a link at once take turns.
        db.sql("SELECT id FROM bill WHERE id = ? AND clinic_id = ? FOR UPDATE")
                .params(billId, clinicId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Bill not found"));
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        db.sql("DELETE FROM payment_link WHERE bill_id = ?").param(billId).update();
        db.sql("INSERT INTO payment_link (token_hash, bill_id, expires_on) VALUES (?, ?, ?)")
                .params(hash(token), billId, calendar.today().plusDays(VALID_DAYS))
                .update();
        audit.record(clinicId, who, "LINK", "Payment link made for bill " + billId);
        return token;
    }

    public Target open(String token) {
        return db.sql("""
                SELECT b.clinic_id, b.id AS bill_id FROM payment_link l JOIN bill b ON b.id = l.bill_id
                WHERE l.token_hash = ? AND l.expires_on >= ?""")
                .params(hash(token == null ? "" : token), calendar.today())
                .query(Target.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("This link has expired or is not valid. Ask your clinic for a new one"));
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
