package demo.payinparts;

import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a patient can do with a payment link. The link decides the bill, never the request. */
@RestController
@RequestMapping("/api/pay")
public class PatientController {
    public record Request(String token, int payments, String cardToken) {}

    public record Payment(long amountCents, LocalDate dueOn, String status) {}

    public record View(String clinic, String description, long totalCents, List<Payment> payments) {}

    private record Bill(String clinic, String descriptionEncrypted, long totalCents) {}

    private final JdbcClient db;
    private final PaymentLinks links;
    private final PlanService plans;
    private final FieldCipher cipher;

    public PatientController(JdbcClient db, PaymentLinks links, PlanService plans, FieldCipher cipher) {
        this.db = db;
        this.links = links;
        this.plans = plans;
        this.cipher = cipher;
    }

    @PostMapping("/view")
    public View view(@RequestBody Request request) {
        long billId = links.open(request.token()).billId();
        Bill bill = db.sql("""
                SELECT c.name AS clinic, b.description_encrypted, b.total_cents
                FROM bill b JOIN clinic c ON c.id = b.clinic_id WHERE b.id = ?""")
                .param(billId)
                .query(Bill.class)
                .single();
        List<Payment> payments = db.sql("""
                SELECT i.amount_cents, i.due_on, i.status FROM installment i
                JOIN payment_plan p ON p.id = i.plan_id WHERE p.bill_id = ? ORDER BY i.position""")
                .param(billId)
                .query(Payment.class)
                .list();
        return new View(bill.clinic(), cipher.decrypt(bill.descriptionEncrypted()), bill.totalCents(), payments);
    }

    @PostMapping("/preview")
    public List<PlanService.Slice> preview(@RequestBody Request request) {
        PaymentLinks.Target target = links.open(request.token());
        return plans.preview(target.clinicId(), target.billId(), request.payments());
    }

    @PostMapping("/plan")
    public View createPlan(@RequestBody Request request) {
        PaymentLinks.Target target = links.open(request.token());
        plans.create(target.clinicId(), "patient", target.billId(), request.payments(), request.cardToken());
        return view(request);
    }
}
