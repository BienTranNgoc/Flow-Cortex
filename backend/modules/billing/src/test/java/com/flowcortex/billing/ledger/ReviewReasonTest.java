package com.flowcortex.billing.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.ledger.LedgerDecision.Applied;
import com.flowcortex.billing.ledger.LedgerDecision.Decision;
import com.flowcortex.billing.ledger.LedgerDecision.Refused;
import com.flowcortex.billing.ledger.LedgerDecision.Skipped;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ReviewReasonTest {

    private static final Decision NOT_ALLOWED = new Refused("undeclared_transition", false);

    private static Optional<ReviewReason> of(Decision decision, MoneyStatus held, MoneyStatus stated,
            boolean withdrawn) {
        return ReviewReason.of(decision, held, Optional.ofNullable(stated), withdrawn);
    }

    private static Decision applied(MoneyStatus from, MoneyStatus to) {
        return new Applied(from, to, null);
    }

    @Test
    void moneyForAClosedOrderIsKeptAndMoneyForAnOpenOneIsNot() {
        Decision paid = applied(MoneyStatus.PENDING, MoneyStatus.SUCCEEDED);

        assertThat(of(paid, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, true))
                .contains(ReviewReason.PAID_AFTER_CLOSE);
        assertThat(of(paid, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, false)).isEmpty();
        assertThat(of(NOT_ALLOWED, MoneyStatus.FAILED, MoneyStatus.SUCCEEDED, false))
                .as("the ledger refuses money after a failure").contains(ReviewReason.PAID_AFTER_CLOSE);
        assertThat(of(new Refused("stale_event", true), MoneyStatus.REFUNDED, MoneyStatus.SUCCEEDED, true))
                .as("this money was seen before").isEmpty();
    }

    @Test
    void aRefundBeforeItsPaymentIsKeptWhateverItsSize() {
        for (MoneyStatus held : new MoneyStatus[] {MoneyStatus.PENDING, MoneyStatus.FAILED, MoneyStatus.EXPIRED}) {
            assertThat(of(NOT_ALLOWED, held, MoneyStatus.REFUNDED, false))
                    .contains(ReviewReason.REFUND_BEFORE_PAYMENT);
            assertThat(of(NOT_ALLOWED, held, MoneyStatus.PARTIALLY_REFUNDED, false))
                    .contains(ReviewReason.REFUND_BEFORE_PAYMENT);
        }
        assertThat(of(new Refused("stale_event", false), MoneyStatus.SUCCEEDED, MoneyStatus.REFUNDED, false))
                .as("dated before the payment").contains(ReviewReason.REFUND_BEFORE_PAYMENT);
    }

    @Test
    void aPartialRefundIsKeptAndAFullOneIsSettledByTheRules() {
        assertThat(of(applied(MoneyStatus.SUCCEEDED, MoneyStatus.PARTIALLY_REFUNDED), MoneyStatus.SUCCEEDED,
                MoneyStatus.PARTIALLY_REFUNDED, false)).contains(ReviewReason.PARTIAL_REFUND);
        assertThat(of(new Refused("amount_mismatch", false), MoneyStatus.SUCCEEDED, MoneyStatus.REFUNDED, false))
                .as("a refund of another amount").contains(ReviewReason.PARTIAL_REFUND);
        assertThat(of(applied(MoneyStatus.SUCCEEDED, MoneyStatus.REFUNDED), MoneyStatus.SUCCEEDED,
                MoneyStatus.REFUNDED, false)).isEmpty();
    }

    @Test
    void aFurtherPartialRefundIsKeptThoughItMovesNothing() {
        assertThat(of(new Skipped("already_in_state"), MoneyStatus.PARTIALLY_REFUNDED,
                MoneyStatus.PARTIALLY_REFUNDED, false)).contains(ReviewReason.PARTIAL_REFUND);
        assertThat(of(new Refused("stale_event", false), MoneyStatus.PARTIALLY_REFUNDED,
                MoneyStatus.PARTIALLY_REFUNDED, false)).contains(ReviewReason.PARTIAL_REFUND);
        assertThat(of(NOT_ALLOWED, MoneyStatus.REFUNDED, MoneyStatus.PARTIALLY_REFUNDED, false))
                .contains(ReviewReason.PARTIAL_REFUND);
    }

    private static PaymentProviderEvent refund(String messageId, String providerId, Long amount, Instant at) {
        return new PaymentProviderEvent("1", "test", Kind.INBOUND_PAYMENT_CALLBACK,
                new Reference("fc_0123456789abcdef0123456789abcdef", messageId, providerId), "partially_refunded",
                null, amount, at, null, Instant.now());
    }

    @Test
    void oneRefundToldTwiceIsOneEventAndAnotherRefundIsNot() {
        Instant at = Instant.parse("2026-12-23T10:00:00Z");
        String first = ReviewReason.PARTIAL_REFUND.eventKey(refund("m1", "T1", 20_000L, at), "ev-1");

        assertThat(ReviewReason.PARTIAL_REFUND.eventKey(refund("m2", "T1", 20_000L, at), "query:2"))
                .isEqualTo(first);
        assertThat(List.of(ReviewReason.PARTIAL_REFUND.eventKey(refund("m3", "T2", 20_000L, at), "ev-3"),
                ReviewReason.PARTIAL_REFUND.eventKey(refund("m3", "T1", 10_000L, at), "ev-3"),
                ReviewReason.PARTIAL_REFUND.eventKey(refund("m3", "T1", 20_000L, at.plusSeconds(1)), "ev-3")))
                .doesNotContain(first).doesNotHaveDuplicates();
        assertThat(ReviewReason.PARTIAL_REFUND.eventKey(refund("m4", null, 20_000L, null), "ev-4"))
                .isEqualTo("ev-4");
        assertThat(ReviewReason.PAID_AFTER_CLOSE.eventKey(refund("m5", "T5", 50_000L, at), "ev-5"))
                .isEqualTo(ReviewReason.PAID_AFTER_CLOSE.eventKey(refund("m6", "T6", 50_000L, at), "ev-6"));
    }

    @Test
    void anAnswerThatChangesNothingOrSaysNothingAboutMoneyIsNotKept() {
        assertThat(of(new Skipped("already_in_state"), MoneyStatus.REFUNDED, MoneyStatus.REFUNDED, false)).isEmpty();
        assertThat(of(NOT_ALLOWED, MoneyStatus.PENDING, null, true)).isEmpty();
        assertThat(of(NOT_ALLOWED, MoneyStatus.SUCCEEDED, MoneyStatus.FAILED, true)).isEmpty();
    }
}
