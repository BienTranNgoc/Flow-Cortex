package com.flowcortex.billing.ledger;

import com.flowcortex.billing.ledger.LedgerDecision.Decision;
import com.flowcortex.billing.ledger.LedgerDecision.Refused;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import java.util.Optional;

/** Why a payment waits for a person: money moved in a way no rule here may settle alone. */
enum ReviewReason {
    PAID_AFTER_CLOSE("paid_after_close"),
    PARTIAL_REFUND("partial_refund"),
    REFUND_BEFORE_PAYMENT("refund_before_payment"),
    /** Never read from a provider's answer: the plan settlement holds the payment itself. */
    PLAN_NOT_APPLICABLE("plan_not_applicable");

    private final String wire;

    ReviewReason(String wire) {
        this.wire = wire;
    }

    String wire() {
        return wire;
    }

    /**
     * @param held the payment's status before the answer
     * @param stated what the answer's code means for money, whether or not the answer was applied
     * @param withdrawn whether the payment's order was closed before any money arrived
     */
    static Optional<ReviewReason> of(Decision decision, MoneyStatus held, Optional<MoneyStatus> stated,
            boolean withdrawn) {
        if (stated.isEmpty()) {
            return Optional.empty();
        }
        boolean unpaid = unpaid(held);
        return switch (stated.get()) {
            case SUCCEEDED -> unpaid && (withdrawn || held == MoneyStatus.FAILED)
                    ? Optional.of(PAID_AFTER_CLOSE) : Optional.empty();
            // Kept whatever the decision: a further partial refund moves no status, yet more money went back.
            case PARTIALLY_REFUNDED -> Optional.of(unpaid ? REFUND_BEFORE_PAYMENT : PARTIAL_REFUND);
            case REFUNDED, DISPUTED -> {
                if (unpaid) {
                    yield Optional.of(REFUND_BEFORE_PAYMENT);
                }
                if (held == MoneyStatus.REFUNDED || held == MoneyStatus.DISPUTED
                        || !(decision instanceof Refused refused)) {
                    yield Optional.empty();
                }
                yield Optional.of("amount_mismatch".equals(refused.reason())
                        ? PARTIAL_REFUND : REFUND_BEFORE_PAYMENT);
            }
            case PENDING, FAILED, EXPIRED -> Optional.empty();
        };
    }

    /** Whether no money had arrived. An order reviewed in this status is held: its credit is never added. */
    static boolean unpaid(MoneyStatus status) {
        return status == MoneyStatus.PENDING || status == MoneyStatus.FAILED || status == MoneyStatus.EXPIRED;
    }

    /**
     * What makes two answers the same event. A refund is known by the provider's own facts, so a callback and a
     * later query about one refund agree; money that came late is kept once per payment.
     */
    String eventKey(PaymentProviderEvent stated, String evidenceRef) {
        if (this == PAID_AFTER_CLOSE) {
            return "payment";
        }
        String providerId = stated.reference().providerTransactionId();
        if (providerId == null && stated.providerTimestamp() == null) {
            return evidenceRef;
        }
        return String.join("|", String.valueOf(providerId), String.valueOf(stated.providerTimestamp()),
                stated.resultCode(), String.valueOf(stated.amount()));
    }
}
