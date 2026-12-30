package demo.payinparts;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Made-up clinics, staff, patients and bills. */
@Component
public class DemoData implements CommandLineRunner {
    static final String DEMO_PASSWORD = "demo-only";

    private final JdbcClient db;
    private final BillStore bills;
    private final SimulatedGateway gateway;
    private final ClinicRecords clinic;
    private final DemoCalendar calendar;
    private final TransactionTemplate tx;
    private final String passwordHash;

    public DemoData(
            JdbcClient db,
            BillStore bills,
            SimulatedGateway gateway,
            ClinicRecords clinic,
            DemoCalendar calendar,
            TransactionTemplate tx,
            PasswordEncoder passwords) {
        this.db = db;
        this.bills = bills;
        this.gateway = gateway;
        this.clinic = clinic;
        this.calendar = calendar;
        this.tx = tx;
        this.passwordHash = passwords.encode(DEMO_PASSWORD);
    }

    @Override
    public void run(String... args) {
        reset();
    }

    public void reset() {
        String[] tables = {"audit_event", "clinic_update", "installment", "payment_plan", "payment_link", "bill", "patient", "staff", "clinic"};
        tx.executeWithoutResult(s -> {
            for (String table : tables) {
                db.sql("DELETE FROM " + table).update();
            }
            addClinic(1, "Riverside Clinic", "riverside");
            addClinic(2, "Hillside Clinic", "hillside");
            bills.add(1, "RV-1001", "Maya Sample", "Knee scan and follow-up", 120_000);
            bills.add(1, "RV-1002", "Omar Placeholder", "Dental treatment", 64_999);
            bills.add(1, "RV-1003", "Lena Example", "Physiotherapy course", 38_050);
            bills.add(2, "HS-1001", "Theo Testcase", "Eye surgery", 210_000);
        });
        gateway.reset();
        clinic.reset();
        calendar.reset();
    }

    private void addClinic(long id, String name, String username) {
        db.sql("INSERT INTO clinic (id, name) VALUES (?, ?)").params(id, name).update();
        db.sql("INSERT INTO staff (username, password_hash, clinic_id) VALUES (?, ?, ?)")
                .params(username, passwordHash, id)
                .update();
    }
}
