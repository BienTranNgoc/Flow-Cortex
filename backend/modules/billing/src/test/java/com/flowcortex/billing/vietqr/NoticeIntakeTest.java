package com.flowcortex.billing.vietqr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.vietqr.VietqrOrderRepository.DecidedNotice;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository.InsertResult;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class NoticeIntakeTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final String CODE = "FCABCDEFGH23";

    private final VietqrOrderRepository orders = mock(VietqrOrderRepository.class);
    private final PaymentWebhookEventRepository inbox = mock(PaymentWebhookEventRepository.class);
    private final LedgerApplier applier = mock(LedgerApplier.class);
    private final NoticeIntake intake = new NoticeIntake(orders, inbox, applier, Clock.fixed(NOW, ZoneOffset.UTC));

    private static byte[] validNotice(String id, String content, long amount) {
        String json = """
                {"id":"%s","gateway":"SIMULATED","transactionDate":"2026-12-23 17:00:00",
                 "content":"%s","transferType":"in","transferAmount":%d}""".formatted(id, content, amount);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static VietqrOrder order() {
        return new VietqrOrder(UUID.randomUUID(), "topup", "topup:" + UUID.randomUUID(), "Goi nho", 50_000L, 100L,
                "pending", "ord-1", "req-1", CODE, NOW.plusSeconds(900), null, null, null);
    }

    @Test
    void rejectsUnreadableAndUnmatchedNoticesWithoutInvokingApplier() {
        byte[] garbage = "not-json".getBytes(StandardCharsets.UTF_8);

        assertThat(intake.receive(garbage, "127.0.0.1")).isEqualTo(NoticeOutcome.NOT_MATCHED);
        verify(inbox).insertRejected(VietqrSimulatedProvider.KEY, "unknown", "unreadable_notice", garbage, "127.0.0.1", NOW);

        byte[] unmatched = validNotice("tx-unmatched", CODE, 50_000L);
        when(orders.findByTransferCodes(Set.of(CODE))).thenReturn(List.of());

        assertThat(intake.receive(unmatched, "10.0.0.1")).isEqualTo(NoticeOutcome.NOT_MATCHED);
        verify(inbox).insertRejected(VietqrSimulatedProvider.KEY, "tx-unmatched", "no_matching_order", unmatched,
                "10.0.0.1", NOW);
        verify(applier, never()).applyPending();
    }

    @Test
    void mapsAcceptedAndDuplicateDecisionsToNoticeOutcomes() {
        VietqrOrder matched = order();
        when(orders.findByTransferCodes(Set.of(CODE))).thenReturn(List.of(matched));

        byte[] raw = validNotice("tx-1", "CK " + CODE, 50_000L);
        when(inbox.insertAccepted(eq(VietqrSimulatedProvider.KEY), eq("tx-1"), any(), eq(raw), eq("10.0.0.2"), eq(NOW)))
                .thenReturn(InsertResult.ACCEPTED);
        when(orders.decision("tx-1")).thenReturn(Optional.of(new DecidedNotice("applied", "provider_code:paid", 50_000L)));

        assertThat(intake.receive(raw, "10.0.0.2")).isEqualTo(NoticeOutcome.PAID);

        ArgumentCaptor<PaymentProviderEvent> eventCaptor = ArgumentCaptor.forClass(PaymentProviderEvent.class);
        verify(inbox).insertAccepted(eq(VietqrSimulatedProvider.KEY), eq("tx-1"), eventCaptor.capture(), eq(raw),
                eq("10.0.0.2"), eq(NOW));
        assertThat(eventCaptor.getValue().reference().operationRef()).isEqualTo("ord-1");
        assertThat(eventCaptor.getValue().amount()).isEqualTo(50_000L);
        verify(applier).applyPending();

        when(inbox.insertAccepted(any(), eq("tx-dup"), any(), any(), any(), any())).thenReturn(InsertResult.DUPLICATE);
        when(orders.decision("tx-dup")).thenReturn(Optional.of(new DecidedNotice("applied", "provider_code:paid", 50_000L)));
        assertThat(intake.receive(validNotice("tx-dup", CODE, 50_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.ALREADY_PROCESSED);

        when(inbox.insertAccepted(any(), any(), any(), any(), any(), any())).thenReturn(InsertResult.ACCEPTED);
        when(orders.decision("tx-paid")).thenReturn(Optional.of(new DecidedNotice("skipped", "already_in_state", 50_000L)));
        assertThat(intake.receive(validNotice("tx-paid", CODE, 50_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.ALREADY_PAID);

        when(orders.decision("tx-stale")).thenReturn(Optional.of(new DecidedNotice("skipped", "stale_event", 50_000L)));
        assertThat(intake.receive(validNotice("tx-stale", CODE, 50_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.ALREADY_PAID);

        when(orders.decision("tx-amt")).thenReturn(Optional.of(new DecidedNotice("refused", "amount_mismatch", 10_000L)));
        assertThat(intake.receive(validNotice("tx-amt", CODE, 10_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.AMOUNT_MISMATCH);

        when(orders.decision("tx-other")).thenReturn(Optional.of(new DecidedNotice("refused", "unknown_reason", 50_000L)));
        assertThat(intake.receive(validNotice("tx-other", CODE, 50_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.PENDING);

        when(orders.decision("tx-undecided")).thenReturn(Optional.empty());
        assertThat(intake.receive(validNotice("tx-undecided", CODE, 50_000L), "10.0.0.2"))
                .isEqualTo(NoticeOutcome.PENDING);
    }
}
