package demo.payinparts;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Made-up patients and bills. */
@Component
public class DemoData implements CommandLineRunner {
    private final JdbcClient db;
    private final FieldCipher cipher;
    private final SimulatedGateway gateway;
    private final ClinicRecords clinic;
    private final DemoCalendar calendar;
    private final TransactionTemplate tx;

    public DemoData(
            JdbcClient db,
            FieldCipher cipher,
            SimulatedGateway gateway,
            ClinicRecords clinic,
            DemoCalendar calendar,
            TransactionTemplate tx) {
        this.db = db;
        this.cipher = cipher;
        this.gateway = gateway;
        this.clinic = clinic;
        this.calendar = calendar;
        this.tx = tx;
    }

    @Override
    public void run(String... args) {
        reset();
    }

    public void reset() {
        tx.executeWithoutResult(s -> {
            for (String table : new String[] {"audit_event", "clinic_update", "installment", "payment_plan", "bill", "patient"}) {
                db.sql("DELETE FROM " + table).update();
            }
            add(1, "Maya Sample", "Knee scan and follow-up", 120_000);
            add(2, "Omar Placeholder", "Dental treatment", 64_999);
            add(3, "Lena Example", "Physiotherapy course", 38_050);
        });
        gateway.reset();
        clinic.reset();
        calendar.reset();
    }

    private void add(long id, String name, String description, long totalCents) {
        db.sql("INSERT INTO patient (id, name_encrypted) VALUES (?, ?)")
                .params(id, cipher.encrypt(name))
                .update();
        db.sql("INSERT INTO bill (id, patient_id, description, total_cents) VALUES (?, ?, ?, ?)")
                .params(id, id, description, totalCents)
                .update();
    }
}
