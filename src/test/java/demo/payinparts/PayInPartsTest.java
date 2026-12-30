package demo.payinparts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import demo.payinparts.SimulatedGateway.NextResult;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class PayInPartsTest {
    private static final Staff RIVERSIDE = new Staff("riverside", "", 1, "Riverside Clinic");

    @Autowired JdbcClient db;
    @Autowired PlanService plans;
    @Autowired ChargeService charges;
    @Autowired ClinicRecords clinic;
    @Autowired SimulatedGateway gateway;
    @Autowired DemoCalendar calendar;
    @Autowired DemoData demoData;
    @Autowired ApiController api;
    @Autowired AuditLog audit;
    @Autowired TransactionTemplate tx;

    @BeforeEach
    void startClean() {
        demoData.reset();
    }

    @ParameterizedTest
    @CsvSource({"120000,6", "64999,3", "38050,12", "100,7", "2,2"})
    void splitAlwaysAddsUpToTheBill(long total, int payments) {
        List<PlanService.Slice> slices = PlanService.split(total, payments, LocalDate.of(2026, 1, 31));
        assertThat(slices).hasSize(payments);
        assertThat(slices.stream().mapToLong(PlanService.Slice::amountCents).sum()).isEqualTo(total);
        assertThat(slices).allMatch(s -> s.amountCents() > 0);
    }

    @Test
    void monthEndDueDatesDoNotDrift() {
        assertThat(PlanService.split(400, 4, LocalDate.of(2026, 1, 31))).extracting(PlanService.Slice::dueOn)
                .containsExactly(
                        LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 31), LocalDate.of(2026, 4, 30));
    }

    @Test
    void refusesCardNumbersAndSecondPlans() {
        assertThatThrownBy(() -> plans.create(1, "tester", bill(1), 3, "4111111111111111")).hasMessageContaining("never a card number");
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        assertThatThrownBy(() -> plans.create(1, "tester", bill(1), 3, "tok_demo_visa")).hasMessageContaining("already has");
    }

    @Test
    void lostAnswerAfterChargeNeverChargesTwice() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        gateway.setNext(NextResult.LOST_AFTER_CHARGE);
        charges.collectDuePayments();
        assertThat(firstStatus()).isEqualTo("CHECKING");

        charges.collectDuePayments();
        assertThat(gateway.timesCharged()).isEqualTo(1);

        charges.checkUnclearPayments();
        charges.collectDuePayments();
        assertThat(firstStatus()).isEqualTo("PAID");
        assertThat(gateway.timesCharged()).isEqualTo(1);
        assertThat(api.state(RIVERSIDE).totals().takenFromCardsCents()).isEqualTo(40_000);
    }

    @Test
    void lostAnswerBeforeChargeIsCollectedOnce() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        gateway.setNext(NextResult.LOST_BEFORE_CHARGE);
        charges.collectDuePayments();
        charges.checkUnclearPayments();
        assertThat(firstStatus()).isEqualTo("SCHEDULED");
        assertThat(gateway.timesCharged()).isZero();

        charges.collectDuePayments();
        assertThat(firstStatus()).isEqualTo("PAID");
        assertThat(gateway.timesCharged()).isEqualTo(1);
    }

    @Test
    void manyRunsAtOnceChargeOnce() throws Exception {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        // Counts calls, because the gateway itself hides a repeated charge with the same key.
        AtomicInteger calls = new AtomicInteger();
        PaymentGateway counting = new PaymentGateway() {
            @Override
            public ChargeResult charge(UUID key, String token, long cents) {
                calls.incrementAndGet();
                return gateway.charge(key, token, cents);
            }

            @Override
            public Optional<String> findReceipt(UUID key) {
                return gateway.findReceipt(key);
            }
        };
        ChargeService shared = new ChargeService(db, counting, calendar, audit, Clock.systemUTC(), tx);
        CyclicBarrier go = new CyclicBarrier(8);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> runs = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                runs.add(pool.submit(() -> {
                    go.await();
                    shared.collectDuePayments();
                    return null;
                }));
            }
            for (Future<?> run : runs) {
                run.get();
            }
        }
        assertThat(calls).hasValue(1);
        assertThat(count("SELECT COUNT(*) FROM audit_event WHERE kind = 'PAID'")).isEqualTo(1);
    }

    @Test
    void crashHalfwayIsRecovered() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        // The card was charged, then the app stopped before saving the result.
        var key = db.sql("SELECT charge_key FROM installment WHERE position = 1").query(UUID.class).single();
        gateway.charge(key, "tok_demo_visa", 40_000);
        db.sql("UPDATE installment SET status = 'CHARGING', claimed_at = ? WHERE position = 1")
                .param(OffsetDateTime.now().minusMinutes(10))
                .update();

        charges.checkUnclearPayments();
        assertThat(firstStatus()).isEqualTo("PAID");
        assertThat(gateway.timesCharged()).isEqualTo(1);
    }

    @Test
    void paymentStillInProgressIsLeftAlone() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        db.sql("UPDATE installment SET status = 'CHARGING', claimed_at = ? WHERE position = 1")
                .param(OffsetDateTime.now())
                .update();
        charges.checkUnclearPayments();
        assertThat(firstStatus()).isEqualTo("CHARGING");
    }

    @Test
    void oneUnexpectedErrorDoesNotStopOtherPayments() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        plans.create(1, "tester", bill(2), 3, "tok_demo_visa");
        PaymentGateway breaksOnce = new PaymentGateway() {
            private boolean broken = true;

            @Override
            public ChargeResult charge(UUID key, String token, long cents) {
                if (broken) {
                    broken = false;
                    throw new IllegalStateException("unreadable answer");
                }
                return gateway.charge(key, token, cents);
            }

            @Override
            public Optional<String> findReceipt(UUID key) {
                return gateway.findReceipt(key);
            }
        };
        new ChargeService(db, breaksOnce, calendar, audit, Clock.systemUTC(), tx).collectDuePayments();
        assertThat(db.sql("SELECT status FROM installment WHERE position = 1 ORDER BY plan_id").query(String.class).list())
                .containsExactly("CHECKING", "PAID");
    }

    @Test
    void clinicUpdateWaitsUntilItCanBeSent() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        charges.collectDuePayments();
        assertThat(api.state(RIVERSIDE).totals().clinicCents()).isZero();
        clinic.deliverUpdates();
        clinic.deliverUpdates();
        assertThat(api.state(RIVERSIDE).totals().clinicCents()).isEqualTo(40_000);
    }

    @Test
    void threeDeclinesGoToAPerson() {
        plans.create(1, "tester", bill(1), 3, "tok_demo_visa");
        for (int i = 0; i < 3; i++) {
            gateway.setNext(NextResult.DECLINE);
            charges.collectDuePayments();
            calendar.skipDays(ChargeService.RETRY_AFTER_DAYS);
        }
        assertThat(firstStatus()).isEqualTo("NEEDS_ATTENTION");
        charges.collectDuePayments();
        assertThat(gateway.timesCharged()).isZero();
    }

    @Test
    void wholePlanMatchesInAllThreePlaces() {
        plans.create(1, "tester", bill(2), 3, "tok_demo_visa");
        for (int i = 0; i < 3; i++) {
            charges.collectDuePayments();
            clinic.deliverUpdates();
            clinic.deliverUpdates();
            calendar.skipMonth();
        }
        var state = api.state(RIVERSIDE);
        assertThat(state.totals().takenFromCardsCents()).isEqualTo(64_999);
        assertThat(state.totals().recordedCents()).isEqualTo(64_999);
        assertThat(state.totals().clinicCents()).isEqualTo(64_999);
        assertThat(state.bills().get(1).planStatus()).isEqualTo("COMPLETE");
    }

    @Test
    void patientDetailsAreEncryptedMaskedAndAudited() {
        List<String> stored = db.sql("SELECT name_encrypted FROM patient").query(String.class).list();
        assertThat(stored).noneMatch(s -> s.contains("Maya"));
        assertThat(api.state(RIVERSIDE).bills().get(0).patient()).isEqualTo("M•••• S.");

        assertThat(api.reveal(RIVERSIDE, bill(1))).containsEntry("name", "Maya Sample");
        var event = api.state(RIVERSIDE).events().get(0);
        assertThat(event.kind()).isEqualTo("VIEWED");
        assertThat(event.message()).doesNotContain("Maya");
    }

    private String firstStatus() {
        return db.sql("SELECT status FROM installment WHERE position = 1").query(String.class).single();
    }

    /** The nth demo bill, counting from 1. */
    private long bill(int n) {
        return db.sql("SELECT id FROM bill ORDER BY id").query(Long.class).list().get(n - 1);
    }

    private long count(String sql) {
        return db.sql(sql).query(Long.class).single();
    }
}
