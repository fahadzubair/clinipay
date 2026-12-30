package demo.payinparts;

import java.util.Optional;
import java.util.UUID;

/** The company that moves the money. The same charge key never takes money twice. */
public interface PaymentGateway {
    ChargeResult charge(UUID chargeKey, String cardToken, long amountCents);

    /** Returns the receipt if money was taken for this key. */
    Optional<String> findReceipt(UUID chargeKey);

    sealed interface ChargeResult {
        record Approved(String receipt) implements ChargeResult {}

        record Declined(String reason) implements ChargeResult {}
    }

    /** No answer came back, so the card may or may not have been charged. */
    class NoAnswerException extends RuntimeException {
        public NoAnswerException(String message) {
            super(message);
        }
    }
}
