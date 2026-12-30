package demo.payinparts;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Stands in for a real payment provider and can be told to misbehave once. */
@Component
public class SimulatedGateway implements PaymentGateway {
    public enum NextResult { APPROVE, DECLINE, LOST_AFTER_CHARGE, LOST_BEFORE_CHARGE }

    public record Taken(int times, long cents) {}

    private record Capture(String receipt, long amountCents) {}

    private final Map<UUID, Capture> captures = new LinkedHashMap<>();
    private NextResult next = NextResult.APPROVE;

    @Override
    public synchronized ChargeResult charge(UUID key, String cardToken, long amountCents) {
        Capture earlier = captures.get(key);
        if (earlier != null) {
            return new ChargeResult.Approved(earlier.receipt());
        }
        NextResult result = next;
        next = NextResult.APPROVE;
        return switch (result) {
            case APPROVE -> new ChargeResult.Approved(capture(key, amountCents));
            case DECLINE -> new ChargeResult.Declined("card declined");
            case LOST_AFTER_CHARGE -> {
                capture(key, amountCents);
                throw new NoAnswerException("connection lost after the charge");
            }
            case LOST_BEFORE_CHARGE -> throw new NoAnswerException("connection lost before the charge");
        };
    }

    private String capture(UUID key, long amountCents) {
        String receipt = "RCPT-" + (1001 + captures.size());
        captures.put(key, new Capture(receipt, amountCents));
        return receipt;
    }

    @Override
    public synchronized Optional<String> findReceipt(UUID key) {
        return Optional.ofNullable(captures.get(key)).map(Capture::receipt);
    }

    public synchronized Taken taken(Collection<UUID> keys) {
        var found = keys.stream().map(captures::get).filter(Objects::nonNull).toList();
        return new Taken(found.size(), found.stream().mapToLong(Capture::amountCents).sum());
    }

    public synchronized int timesCharged() {
        return captures.size();
    }

    public synchronized NextResult next() {
        return next;
    }

    public synchronized void setNext(NextResult result) {
        next = result;
    }

    synchronized void reset() {
        captures.clear();
        next = NextResult.APPROVE;
    }
}
