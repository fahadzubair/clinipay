package demo.payinparts;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {
    public record NewPlan(long billId, int payments, String cardToken) {}

    public record NextResult(SimulatedGateway.NextResult result) {}

    public record BillView(long id, String patient, String description, long totalCents, long paidCents, String planStatus) {}

    public record PaymentView(
            long id, long billId, int position, long amountCents, LocalDate dueOn, String status, int declines, String receipt) {}

    public record EventView(LocalDate happenedOn, String kind, String message) {}

    public record Totals(long takenFromCardsCents, int timesCharged, long recordedCents, long clinicCents) {}

    public record State(
            LocalDate today,
            SimulatedGateway.NextResult nextResult,
            Totals totals,
            List<BillView> bills,
            List<PaymentView> payments,
            List<EventView> events) {}

    private record BillRow(
            long id, String nameEncrypted, String description, long totalCents, long paidCents, String planStatus) {}

    private final JdbcClient db;
    private final PlanService plans;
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
            ChargeService charges,
            ClinicRecords clinic,
            SimulatedGateway gateway,
            DemoCalendar calendar,
            FieldCipher cipher,
            AuditLog audit,
            DemoData demoData) {
        this.db = db;
        this.plans = plans;
        this.charges = charges;
        this.clinic = clinic;
        this.gateway = gateway;
        this.calendar = calendar;
        this.cipher = cipher;
        this.audit = audit;
        this.demoData = demoData;
    }

    @GetMapping("/state")
    public State state() {
        List<BillView> bills = db.sql("""
                SELECT b.id, pt.name_encrypted, b.description, b.total_cents, p.status AS plan_status,
                  COALESCE((SELECT SUM(i.amount_cents) FROM installment i
                            WHERE i.plan_id = p.id AND i.status = 'PAID'), 0) AS paid_cents
                FROM bill b JOIN patient pt ON pt.id = b.patient_id
                LEFT JOIN payment_plan p ON p.bill_id = b.id ORDER BY b.id""")
                .query(BillRow.class)
                .list()
                .stream()
                .map(r -> new BillView(
                        r.id(), mask(cipher.decrypt(r.nameEncrypted())), r.description(), r.totalCents(), r.paidCents(), r.planStatus()))
                .toList();
        List<PaymentView> payments = db.sql("""
                SELECT i.id, p.bill_id, i.position, i.amount_cents, i.due_on, i.status, i.declines, i.receipt
                FROM installment i JOIN payment_plan p ON p.id = i.plan_id ORDER BY p.bill_id, i.position""")
                .query(PaymentView.class)
                .list();
        List<EventView> events = db.sql("SELECT happened_on, kind, message FROM audit_event ORDER BY id DESC LIMIT 30")
                .query(EventView.class)
                .list();
        long recorded = bills.stream().mapToLong(BillView::paidCents).sum();
        Totals totals = new Totals(gateway.totalTakenCents(), gateway.timesCharged(), recorded, clinic.totalCents());
        return new State(calendar.today(), gateway.next(), totals, bills, payments, events);
    }

    @GetMapping("/preview")
    public List<PlanService.Slice> preview(@RequestParam("billId") long billId, @RequestParam("payments") int payments) {
        return plans.preview(billId, payments);
    }

    @PostMapping("/plans")
    public State createPlan(@RequestBody NewPlan plan) {
        plans.create(plan.billId(), plan.payments(), plan.cardToken());
        return state();
    }

    @PostMapping("/next-result")
    public State nextResult(@RequestBody NextResult next) {
        if (next.result() == null) {
            throw new IllegalArgumentException("Choose a result");
        }
        gateway.setNext(next.result());
        return state();
    }

    @PostMapping("/collect")
    public State collect() {
        charges.collectDuePayments();
        clinic.deliverUpdates();
        return state();
    }

    @PostMapping("/check")
    public State check() {
        charges.checkUnclearPayments();
        clinic.deliverUpdates();
        return state();
    }

    @PostMapping("/next-month")
    public State nextMonth() {
        calendar.skipMonth();
        return state();
    }

    @PostMapping("/patients/{id}/reveal")
    public Map<String, String> reveal(@PathVariable("id") long id) {
        String name = db.sql("SELECT name_encrypted FROM patient WHERE id = ?")
                .param(id)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new IllegalArgumentException("Patient not found"));
        audit.record("VIEWED", "Name of patient " + id + " was viewed");
        return Map.of("name", cipher.decrypt(name));
    }

    @PostMapping("/reset")
    public State reset() {
        demoData.reset();
        return state();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> badRequest(IllegalArgumentException e) {
        return Map.of("error", e.getMessage());
    }

    /** "Maya Sample" becomes "M•••• S.". */
    static String mask(String name) {
        String[] parts = name.trim().split("\\s+");
        String first = parts[0].charAt(0) + "••••";
        return parts.length == 1 ? first : first + " " + parts[parts.length - 1].charAt(0) + ".";
    }
}
