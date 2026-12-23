package com.flowcortex.credit.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.PaidTopup;
import com.flowcortex.billing.api.PaidTopups;
import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository;
import com.flowcortex.credit.infrastructure.CreditPurchaseRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class CreditPurchasesTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private final PaidTopups topups = mock(PaidTopups.class);
    private final CreditPurchaseRepository repository = mock(CreditPurchaseRepository.class);
    private final CreditPurchases purchases = new CreditPurchases(topups, repository, CLOCK);
    private final UUID payment = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();

    private void stands(String status, boolean reversed) {
        when(topups.find(payment)).thenReturn(Optional.of(new PaidTopup(payment, member, 500, status, reversed)));
    }

    private PaymentStatusChangedEvent event(String kind, Long credits, String to) {
        return new PaymentStatusChangedEvent(payment, member, kind, "item", 50_000, credits, "pending", to, "evidence",
                NOW);
    }

    @Test
    void aPaidTopupIsCreditedAndMarkedWithoutAReversal() {
        stands("succeeded", false);
        when(repository.credit(payment, member, 500, NOW)).thenReturn(true);

        assertThat(purchases.settle(payment)).isTrue();

        verify(repository, never()).reverse(any(), any(), anyLong(), any());
        verify(topups).markFulfilled(payment, "succeeded");
    }

    @Test
    void aReversedTopupIsCreditedBeforeItIsTakenBackSoOrderOfEventsDoesNotMatter() {
        stands("refunded", true);
        when(repository.reverse(payment, member, 500, NOW)).thenReturn(OptionalLong.of(120));

        assertThat(purchases.settle(payment)).isTrue();

        InOrder order = inOrder(repository, topups);
        order.verify(repository).credit(payment, member, 500, NOW);
        order.verify(repository).reverse(payment, member, 500, NOW);
        order.verify(topups).markFulfilled(payment, "refunded");
    }

    @Test
    void aPartialRefundTakesNothingBackByItself() {
        stands("partially_refunded", false);

        assertThat(purchases.settle(payment)).isTrue();

        verify(repository, never()).reverse(any(), any(), anyLong(), any());
        verify(topups).markFulfilled(payment, "partially_refunded");
    }

    @Test
    void aPaymentThatWasNeverPaidMovesNothing() {
        when(topups.find(payment)).thenReturn(Optional.empty());

        assertThat(purchases.settle(payment)).isFalse();
        verifyNoInteractions(repository);
    }

    @Test
    void theListenerSettlesACheckoutTopupAndLeavesAPlanPurchaseAndAVietqrTopupAlone() {
        PaidTopupListener listener = new PaidTopupListener(purchases);
        when(topups.find(payment)).thenReturn(Optional.empty());

        listener.on(event("plan_purchase", null, "succeeded"));
        listener.on(event("topup", 10_000L, "succeeded"));
        verifyNoInteractions(topups);
        listener.on(event("topup", null, "succeeded"));
        verify(topups).find(payment);
    }

    @Test
    void theVietqrListenerAddsNothingForACheckoutTopup() {
        CreditLedgerRepository ledger = mock(CreditLedgerRepository.class);
        TopupCreditListener listener = new TopupCreditListener(ledger, CLOCK);

        listener.on(event("topup", null, "succeeded"));
        verifyNoInteractions(ledger);
        listener.on(event("topup", 10_000L, "succeeded"));
        verify(ledger).topup(any(), eq(member), eq(payment), eq(10_000L), eq(NOW));
    }

    @Test
    void theReconcileJobSettlesEachMissingOneAndGoesOnPastAFailure() {
        UUID broken = UUID.randomUUID();
        when(topups.unfulfilled(NOW.minus(PaidTopupReconcileJob.GRACE), PaidTopupReconcileJob.BATCH_SIZE))
                .thenReturn(List.of(new PaidTopup(broken, member, 1, "succeeded", false),
                        new PaidTopup(payment, member, 500, "succeeded", false)));
        doThrow(new IllegalStateException("down")).when(topups).find(broken);
        stands("succeeded", false);
        PaidTopupReconcileJob job = new PaidTopupReconcileJob(topups, purchases, CLOCK);

        assertThatCode(job::run).doesNotThrowAnyException();

        verify(topups).unfulfilled(any(), anyInt());
        verify(repository).credit(payment, member, 500, NOW);
        verify(topups).markFulfilled(payment, "succeeded");
    }
}
