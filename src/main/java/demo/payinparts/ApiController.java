package demo.payinparts;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {
    public record NewPlan(long billId, int payments, String cardToken) {}

    public record NextResult(SimulatedGateway.NextResult result) {}

    public record BillView(long id, String reference, String patient, String description, long totalCents, long paidCents, String planStatus) {}

    public record PaymentView(
            long id, long billId, int position, long amountCents, LocalDate dueOn, String status, int declines, String receipt) {}

    public record EventView(LocalDate happenedOn, String who, String kind, String message) {}

    public record Totals(long takenFromCardsCents, int timesCharged, long recordedCents, long clinicCents) {}

    public record State(
            String clinic,
            String signedInAs,
            LocalDate today,
            SimulatedGateway.NextResult nextResult,
            Totals totals,
            List<BillView> bills,
            List<PaymentView> payments,
            List<EventView> events) {}

    private record BillRow(
            long id, String reference, String nameEncrypted, String descriptionEncrypted, long totalCents, long paidCents, String planStatus) {}

    private record PaymentKey(long id, UUID chargeKey) {}

    private final JdbcClient db;
    private final PlanService plans;
    private final BillUpload upload;
    private final PaymentLinks links;
    private final ChargeService charges;
    private final ClinicRecords clinic;
    private final SimulatedGateway gateway;
    private final DemoCalendar calendar;
    private final FieldCipher cipher;
    private final AuditLog audit;
    private final DemoData demoData;

    public ApiController(
            JdbcClient db,
            PlanService plans,
            BillUpload upload,
            PaymentLinks links,
            ChargeService charges,
            ClinicRecords clinic,
            SimulatedGateway gateway,
            DemoCalendar calendar,
            FieldCipher cipher,
            AuditLog audit,
            DemoData demoData) {
        this.db = db;
        this.plans = plans;
        this.upload = upload;
        this.links = links;
        this.charges = charges;
        this.clinic = clinic;
        this.gateway = gateway;
        this.calendar = calendar;
        this.cipher = cipher;
        this.audit = audit;
        this.demoData = demoData;
    }

    @GetMapping("/state")
    public State state(@AuthenticationPrincipal Staff staff) {
        List<BillView> bills = db.sql("""
                SELECT b.id, b.reference, pt.name_encrypted, b.description_encrypted, b.total_cents, p.status AS plan_status,
                  COALESCE((SELECT SUM(i.amount_cents) FROM installment i
                            WHERE i.plan_id = p.id AND i.status = 'PAID'), 0) AS paid_cents
                FROM bill b JOIN patient pt ON pt.id = b.patient_id
                LEFT JOIN payment_plan p ON p.bill_id = b.id WHERE b.clinic_id = ? ORDER BY b.id""")
                .param(staff.clinicId())
                .query(BillRow.class)
                .list()
                .stream()
                .map(r -> new BillView(
                        r.id(), r.reference(), mask(cipher.decrypt(r.nameEncrypted())), cipher.decrypt(r.descriptionEncrypted()), r.totalCents(), r.paidCents(), r.planStatus()))
                .toList();
        List<PaymentView> payments = db.sql("""
                SELECT i.id, p.bill_id, i.position, i.amount_cents, i.due_on, i.status, i.declines, i.receipt
                FROM installment i JOIN payment_plan p ON p.id = i.plan_id
                JOIN bill b ON b.id = p.bill_id WHERE b.clinic_id = ? ORDER BY p.bill_id, i.position""")
                .param(staff.clinicId())
                .query(PaymentView.class)
                .list();
        List<EventView> events = db.sql("SELECT happened_on, who, kind, message FROM audit_event WHERE clinic_id = ? ORDER BY id DESC LIMIT 30")
                .param(staff.clinicId())
                .query(EventView.class)
                .list();
        List<PaymentKey> keys = db.sql("""
                SELECT i.id, i.charge_key FROM installment i JOIN payment_plan p ON p.id = i.plan_id
                JOIN bill b ON b.id = p.bill_id WHERE b.clinic_id = ?""")
                .param(staff.clinicId())
                .query(PaymentKey.class)
                .list();
        var taken = gateway.taken(keys.stream().map(PaymentKey::chargeKey).toList());
        long recorded = bills.stream().mapToLong(BillView::paidCents).sum();
        Totals totals = new Totals(
                taken.cents(), taken.times(), recorded, clinic.totalCents(keys.stream().map(PaymentKey::id).toList()));
        return new State(staff.clinicName(), staff.getUsername(), calendar.today(), gateway.next(), totals, bills, payments, events);
    }

    /** Checks a CSV file of bills. With save=true and no problems, it also adds them. */
    @PostMapping(path = "/bills/upload", consumes = "text/csv")
    public BillUpload.Result uploadBills(
            @AuthenticationPrincipal Staff staff, @RequestParam("save") boolean save, InputStream file) throws IOException {
        return upload.upload(staff.clinicId(), staff.getUsername(), file.readNBytes(BillUpload.MAX_BYTES + 1), save);
    }

    @PostMapping("/plans")
    public State createPlan(@AuthenticationPrincipal Staff staff, @RequestBody NewPlan plan) {
        plans.create(staff.clinicId(), staff.getUsername(), plan.billId(), plan.payments(), plan.cardToken());
        return state(staff);
    }

    @PostMapping("/next-result")
    public State nextResult(@AuthenticationPrincipal Staff staff, @RequestBody NextResult next) {
        if (next.result() == null) {
            throw new IllegalArgumentException("Choose a result");
        }
        gateway.setNext(next.result());
        return state(staff);
    }

    @PostMapping("/collect")
    public State collect(@AuthenticationPrincipal Staff staff) {
        charges.collectDuePayments();
        clinic.deliverUpdates();
        return state(staff);
    }

    @PostMapping("/check")
    public State check(@AuthenticationPrincipal Staff staff) {
        charges.checkUnclearPayments();
        clinic.deliverUpdates();
        return state(staff);
    }

    @PostMapping("/next-month")
    public State nextMonth(@AuthenticationPrincipal Staff staff) {
        calendar.skipMonth();
        return state(staff);
    }

    @PostMapping("/bills/{id}/link")
    public Map<String, String> createLink(@AuthenticationPrincipal Staff staff, @PathVariable("id") long billId) {
        // The part after # stays in the browser, so the secret is not written to web server logs.
        return Map.of("path", "/pay.html#" + links.create(staff.clinicId(), staff.getUsername(), billId));
    }

    @PostMapping("/bills/{id}/reveal")
    public Map<String, String> reveal(@AuthenticationPrincipal Staff staff, @PathVariable("id") long billId) {
        String name = db.sql("""
                SELECT pt.name_encrypted FROM bill b JOIN patient pt ON pt.id = b.patient_id
                WHERE b.id = ? AND b.clinic_id = ?""")
                .params(billId, staff.clinicId())
                .query(String.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Bill not found"));
        audit.record(staff.clinicId(), staff.getUsername(), "VIEWED", "Patient name on bill " + billId + " was viewed");
        return Map.of("name", cipher.decrypt(name));
    }

    @PostMapping("/reset")
    public State reset(@AuthenticationPrincipal Staff staff) {
        demoData.reset();
        return state(staff);
    }

    /** "Maya Sample" becomes "M•••• S.". */
    static String mask(String name) {
        String[] parts = name.trim().split("\\s+");
        String first = parts[0].charAt(0) + "••••";
        return parts.length == 1 ? first : first + " " + parts[parts.length - 1].charAt(0) + ".";
    }
}
