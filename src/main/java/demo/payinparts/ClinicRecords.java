package demo.payinparts;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Sends paid amounts to the clinic's own system (simulated by a map keyed by payment). */
@Service
public class ClinicRecords {
    private record Update(long installmentId, long amountCents) {}

    private final Map<Long, Long> clinicSystem = new ConcurrentHashMap<>();
    private final JdbcClient db;

    public ClinicRecords(JdbcClient db) {
        this.db = db;
    }

    public void deliverUpdates() {
        List<Update> waiting = db.sql("SELECT installment_id, amount_cents FROM clinic_update WHERE NOT delivered")
                .query(Update.class)
                .list();
        for (Update update : waiting) {
            // Sending the same update twice has no extra effect, so a crash between these lines is harmless.
            clinicSystem.put(update.installmentId(), update.amountCents());
            db.sql("UPDATE clinic_update SET delivered = TRUE WHERE installment_id = ?")
                    .param(update.installmentId())
                    .update();
        }
    }

    public long totalCents(Collection<Long> installmentIds) {
        return installmentIds.stream().mapToLong(id -> clinicSystem.getOrDefault(id, 0L)).sum();
    }

    void reset() {
        clinicSystem.clear();
    }
}
