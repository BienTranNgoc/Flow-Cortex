package com.flowcortex.billing.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.refund.RefundRequestRepository.PaymentRow;
import com.flowcortex.billing.refund.RefundRequestRepository.RequestFlags;
import com.flowcortex.billing.refund.RefundRequestRepository.RequestRow;
import com.flowcortex.billing.refund.RefundResponses.ChangeOfMindResponse;
import com.flowcortex.billing.refund.RefundResponses.LatestRefundRequestResponse;
import com.flowcortex.billing.refund.RefundResponses.RefundEligibilityResponse;
import com.flowcortex.billing.refund.RefundResponses.RefundRequestView;
import com.flowcortex.billing.refund.TurnStanding.CountableRequest;
import com.flowcortex.billing.settings.PaymentSettingGroup;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RefundRequestsTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID MEMBER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TX = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID REQ = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final RefundRequestRepository repo = mock(RefundRequestRepository.class);
    private final Settings settings = mock(Settings.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RefundTelemetry telemetry = new RefundTelemetry(meters);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final RefundRequests service = new RefundRequests(repo, settings, telemetry, clock);

    @BeforeEach
    void setupSettings() {
        when(settings.get(RefundSettings.SURFACE_ENABLED)).thenReturn(read(true));
        when(settings.get(RefundSettings.REFUND_ENABLED)).thenReturn(read(true));
        when(settings.get(RefundSettings.LIMIT_ENABLED)).thenReturn(read(true));
        when(settings.get(RefundSettings.LIMIT_USES)).thenReturn(read(2));
        when(settings.get(RefundSettings.LIMIT_WINDOW_MONTHS)).thenReturn(read(6));
    }

    private static <T> SettingRead<T> read(T value) {
        return new SettingRead<>(value, value, SettingSource.DEFAULT);
    }

    private static PaymentRow settledPayment(Instant paidAt) {
        return new PaymentRow(TX, "plan_purchase", "pro:monthly", 199_000L, "VND", "succeeded", paidAt, "momo");
    }

    private static RequestRow requestRow(String status, Instant decidedAt, String note) {
        return new RequestRow(REQ, "HT-000001", status, "Không phù hợp nhu cầu sử dụng",
                NOW.minusSeconds(3600), decidedAt, note);
    }

    @Test
    void eligibilityThrowsWhenPaymentMissing() {
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.eligibility(MEMBER, TX))
                .isInstanceOf(RefundTransactionNotFoundException.class);
    }

    @Test
    void eligibilityCoversSettledPendingAndUnpaidCases() {
        Instant paidAt = NOW.minusSeconds(86_400L * 2);
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(paidAt)));
        when(repo.countableSince(eq(MEMBER), any())).thenReturn(List.of());
        when(repo.flags(MEMBER, TX)).thenReturn(new RequestFlags(false, false));
        when(repo.latest(MEMBER, TX)).thenReturn(Optional.of(requestRow("pending", null, null)));

        RefundEligibilityResponse res = service.eligibility(MEMBER, TX);

        assertThat(res.right().verdict()).isEqualTo("permitted");
        assertThat(res.right().refusal()).isNull();
        assertThat(res.daysElapsed()).isEqualTo(2);
        assertThat(res.cancellable()).isTrue();
        assertThat(res.request().code()).isEqualTo("HT-000001");
        assertThat(res.request().processingAt()).isNull();
        assertThat(res.request().rejectedAt()).isNull();

        PaymentRow unpaid = new PaymentRow(TX, "plan_purchase", "pro:monthly", 199_000L, "VND", "pending", null,
                "momo");
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(unpaid));
        when(repo.latest(MEMBER, TX)).thenReturn(Optional.of(requestRow("approved", NOW, "ok")));

        RefundEligibilityResponse unpaidRes = service.eligibility(MEMBER, TX, NOW);
        assertThat(unpaidRes.paidAt()).isNull();
        assertThat(unpaidRes.daysElapsed()).isNull();
        assertThat(unpaidRes.cancellable()).isFalse();
        assertThat(unpaidRes.right().refusal()).isEqualTo("not_settled");
        assertThat(unpaidRes.request().processingAt()).isEqualTo(NOW);
        assertThat(unpaidRes.request().rejectedAt()).isNull();
    }

    @Test
    void viewMapsAutoApprovedAndRejectedStatuses() {
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(NOW.minusSeconds(100))));
        when(repo.latest(MEMBER, TX)).thenReturn(Optional.of(requestRow("auto_approved", NOW, "auto")));

        LatestRefundRequestResponse auto = service.latest(MEMBER, TX);
        assertThat(auto.request().processingAt()).isEqualTo(NOW);
        assertThat(auto.request().rejectedAt()).isNull();

        when(repo.latest(MEMBER, TX)).thenReturn(Optional.of(requestRow("rejected", NOW, "reason")));
        LatestRefundRequestResponse rejected = service.latest(MEMBER, TX);
        assertThat(rejected.request().processingAt()).isNull();
        assertThat(rejected.request().rejectedAt()).isEqualTo(NOW);
        assertThat(rejected.request().rejectionReason()).isEqualTo("reason");

        when(repo.latest(MEMBER, TX)).thenReturn(Optional.empty());
        assertThat(service.latest(MEMBER, TX).request()).isNull();
    }

    @Test
    void latestThrowsWhenPaymentNotFound() {
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.latest(MEMBER, TX))
                .isInstanceOf(RefundTransactionNotFoundException.class);
    }

    @Test
    void changeOfMindHandlesSurfaceOffAndOnWithAndWithoutPurchase() {
        when(settings.get(RefundSettings.SURFACE_ENABLED)).thenReturn(read(false));

        ChangeOfMindResponse off = service.changeOfMind(MEMBER);
        assertThat(off.surfaceEnabled()).isFalse();
        assertThat(off.available()).isFalse();
        assertThat(off.right()).isNull();
        assertThat(off.turns()).isNull();

        when(settings.get(RefundSettings.SURFACE_ENABLED)).thenReturn(read(true));
        when(settings.get(RefundSettings.REFUND_ENABLED)).thenReturn(read(false));
        when(repo.countableSince(eq(MEMBER), any())).thenReturn(List.of());
        when(repo.latestPlanPurchase(MEMBER)).thenReturn(Optional.empty());

        ChangeOfMindResponse noPurchase = service.changeOfMind(MEMBER, NOW);
        assertThat(noPurchase.surfaceEnabled()).isTrue();
        assertThat(noPurchase.available()).isFalse();
        assertThat(noPurchase.right()).isNull();
        assertThat(noPurchase.turns()).isNotNull();

        PaymentRow payment = settledPayment(NOW.minusSeconds(3600));
        when(settings.get(RefundSettings.REFUND_ENABLED)).thenReturn(read(true));
        when(repo.latestPlanPurchase(MEMBER)).thenReturn(Optional.of(payment));
        when(repo.flags(MEMBER, TX)).thenReturn(new RequestFlags(false, false));
        when(repo.latest(MEMBER, TX)).thenReturn(Optional.of(requestRow("pending", null, null)));

        ChangeOfMindResponse withPurchase = service.changeOfMind(MEMBER);
        assertThat(withPurchase.surfaceEnabled()).isTrue();
        assertThat(withPurchase.available()).isTrue();
        assertThat(withPurchase.right().transactionId()).isEqualTo(TX);
        assertThat(withPurchase.right().request().code()).isEqualTo("HT-000001");
    }

    @Test
    void requestReturnsExistingPendingUnderLock() {
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(NOW.minusSeconds(100))));
        when(repo.pending(MEMBER, TX)).thenReturn(Optional.of(requestRow("pending", null, null)));

        RefundRequestView view = service.request(MEMBER, TX, "   ");

        assertThat(view.code()).isEqualTo("HT-000001");
        verify(repo).lockMember(MEMBER);
        verify(repo, never()).insertPending(any(), any(), any(), any(), any());
        assertThat(meters.counter("billing.refund.request", "outcome", "existing", "refusal", "none").count())
                .isEqualTo(1.0);
    }

    @Test
    void requestCreatesNewWithTrimmedOrDefaultReasonAndHandlesConflictRace() {
        PaymentRow payment = settledPayment(NOW.minusSeconds(100));
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(payment));
        when(repo.pending(MEMBER, TX)).thenReturn(Optional.empty());
        when(repo.countableSince(eq(MEMBER), any())).thenReturn(List.of());
        when(repo.flags(MEMBER, TX)).thenReturn(new RequestFlags(false, false));
        RequestRow created = requestRow("pending", null, null);
        when(repo.insertPending(any(), eq(MEMBER), eq(TX), eq("Lý do hoàn tiền hợp lệ"), eq(NOW)))
                .thenReturn(Optional.of(created));

        RefundRequestView view = service.request(MEMBER, TX, "  Lý do hoàn tiền hợp lệ  ");
        assertThat(view.code()).isEqualTo("HT-000001");
        assertThat(meters.counter("billing.refund.request", "outcome", "created", "refusal", "none").count())
                .isEqualTo(1.0);

        when(repo.insertPending(any(), eq(MEMBER), eq(TX),
                eq("Khách sử dụng quyền đổi ý trong những ngày đầu sau khi thanh toán."), eq(NOW)))
                .thenReturn(Optional.empty());
        when(repo.pending(MEMBER, TX)).thenReturn(Optional.empty(), Optional.of(created));

        RefundRequestView raced = service.request(MEMBER, TX, null);
        assertThat(raced.id()).isEqualTo(REQ);
        assertThat(meters.counter("billing.refund.request", "outcome", "existing", "refusal", "none").count())
                .isEqualTo(1.0);

        when(repo.pending(MEMBER, TX)).thenReturn(Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> service.request(MEMBER, TX, "   "))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void requestThrowsWhenMissingOrNotEligible() {
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.request(MEMBER, TX, null))
                .isInstanceOf(RefundTransactionNotFoundException.class);

        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(NOW.minusSeconds(100))),
                Optional.empty());
        when(repo.pending(MEMBER, TX)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.request(MEMBER, TX, null))
                .isInstanceOf(RefundTransactionNotFoundException.class);

        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(NOW.minusSeconds(86_400L * 30))));
        when(repo.countableSince(eq(MEMBER), any())).thenReturn(List.of(
                new CountableRequest("approved", NOW.minusSeconds(500))));
        when(repo.flags(MEMBER, TX)).thenReturn(new RequestFlags(false, false));

        assertThatThrownBy(() -> service.request(MEMBER, TX, null))
                .isInstanceOf(RefundNotEligibleException.class);
        assertThat(meters.counter("billing.refund.request", "outcome", "refused", "refusal", "window_elapsed").count())
                .isEqualTo(1.0);
    }

    @Test
    void aSimulatedPaymentIsRefusedForEligibilityAndRequestAndNothingIsStored() {
        PaymentRow simulated = new PaymentRow(TX, "topup", "topup:pkg", 60_000L, "VND", "succeeded",
                NOW.minusSeconds(100), "vietqr");
        when(repo.findPayment(MEMBER, TX)).thenReturn(Optional.of(simulated));
        when(repo.pending(MEMBER, TX)).thenReturn(Optional.empty());
        when(repo.latest(MEMBER, TX)).thenReturn(Optional.empty());
        when(repo.countableSince(eq(MEMBER), any())).thenReturn(List.of());
        when(repo.flags(MEMBER, TX)).thenReturn(new RequestFlags(false, false));

        assertThat(service.eligibility(MEMBER, TX).right().refusal()).isEqualTo("simulated_payment");
        assertThatThrownBy(() -> service.request(MEMBER, TX, null))
                .isInstanceOf(RefundNotEligibleException.class);
        verify(repo, never()).insertPending(any(), any(), any(), any(), any());
    }

    @Test
    void cancelCoversMissingRefusedAndSuccess() {
        when(repo.lockPayment(MEMBER, TX)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancel(MEMBER, TX))
                .isInstanceOf(RefundTransactionNotFoundException.class);

        when(repo.lockPayment(MEMBER, TX)).thenReturn(Optional.of(settledPayment(NOW)));
        when(repo.cancelPending(MEMBER, TX, NOW)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancel(MEMBER, TX))
                .isInstanceOf(RefundRequestNotCancellableException.class);
        assertThat(meters.counter("billing.refund.request", "outcome", "cancel_refused", "refusal", "none").count())
                .isEqualTo(1.0);

        when(repo.cancelPending(MEMBER, TX, NOW)).thenReturn(Optional.of(requestRow("cancelled", NOW, null)));
        RefundRequestView cancelled = service.cancel(MEMBER, TX);
        assertThat(cancelled.status()).isEqualTo("cancelled");
        assertThat(meters.counter("billing.refund.request", "outcome", "cancelled", "refusal", "none").count())
                .isEqualTo(1.0);
    }

    @Test
    void refundSettingsDeclarationsAndMetadata() {
        RefundSettings cfg = new RefundSettings();
        assertThat(cfg.customerRefundSurfaceSetting().configuredValue()).isNull();
        assertThat(cfg.customerRefundSetting().configuredValue()).isNull();
        assertThat(cfg.changeOfMindLimitEnabledSetting().configuredValue()).isNull();
        assertThat(cfg.changeOfMindLimitUsesSetting().configuredValue()).isEqualTo(2);
        assertThat(cfg.changeOfMindLimitWindowMonthsSetting().configuredValue()).isEqualTo(6);
        assertThat(cfg.customerRefundSurfaceMeta().group()).isEqualTo(PaymentSettingGroup.REFUND);
        assertThat(cfg.customerRefundMeta().dangerous()).isTrue();
        assertThat(cfg.changeOfMindLimitEnabledMeta().dangerous()).isFalse();
        assertThat(cfg.changeOfMindLimitUsesMeta().key()).isEqualTo(RefundSettings.LIMIT_USES.name());
        assertThat(cfg.changeOfMindLimitWindowMonthsMeta().key()).isEqualTo(RefundSettings.LIMIT_WINDOW_MONTHS.name());
    }
}
