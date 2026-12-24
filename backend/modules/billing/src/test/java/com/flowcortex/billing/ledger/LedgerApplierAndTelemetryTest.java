package com.flowcortex.billing.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.billing.ledger.CallbackInbox.Claimed;
import com.flowcortex.billing.ledger.LedgerDecision.Applied;
import com.flowcortex.billing.ledger.LedgerDecision.ProviderFacts;
import com.flowcortex.billing.ledger.LedgerDecision.Refused;
import com.flowcortex.billing.ledger.LedgerDecision.Skipped;
import com.flowcortex.billing.ledger.LedgerDecision.TransactionSnapshot;
import com.flowcortex.billing.ledger.PaymentTransactionRepository.EventFacts;
import com.flowcortex.billing.ledger.ProviderAnswerApplier.AnswerApplication;
import com.flowcortex.billing.ledger.ProviderAnswerApplier.MoneyReading;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class LedgerApplierAndTelemetryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID CB = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final String ORDER_REF = "fc_0123456789abcdef0123456789abcdef";

    private static PaymentProviderEvent event(String code, Long amount) {
        return new PaymentProviderEvent("1", "momo", Kind.INBOUND_PAYMENT_CALLBACK,
                new Reference(ORDER_REF, UUID.randomUUID().toString(), "4088878653"),
                code, "OK", amount, NOW, "qr", NOW);
    }

    @Test
    void providerAnswerApplierCoversEmptyMissingRefusedAndApplied() {
        PaymentTransactionRepository payments = mock(PaymentTransactionRepository.class);
        ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
        PaymentReviewRepository reviews = mock(PaymentReviewRepository.class);
        ProviderAnswerApplier applier = new ProviderAnswerApplier(payments, reviews, publisher);

        AnswerApplication empty = applier.apply("momo", Optional.empty(), "ev-0", NOW);
        assertThat(empty.decision()).isInstanceOf(Refused.class);
        assertThat(empty.reading().derived()).isEmpty();
        assertThat(empty.reading().codeMoney()).isEmpty();

        PaymentProviderEvent success = event("0", 50_000L);
        when(payments.lockByOrderRef("momo", ORDER_REF)).thenReturn(Optional.empty());
        AnswerApplication missing = applier.apply("momo", Optional.of(success), "ev-1", NOW);
        assertThat(missing.decision()).isInstanceOf(Refused.class);
        assertThat(missing.reading().codeMoney()).contains(MoneyStatus.SUCCEEDED);

        TransactionSnapshot pending = new TransactionSnapshot(TX, MoneyStatus.PENDING, 50_000L, null);
        when(payments.lockByOrderRef("momo", ORDER_REF)).thenReturn(Optional.of(pending));
        PaymentProviderEvent mismatch = event("0", 99_000L);
        AnswerApplication amountRefused = applier.apply("momo", Optional.of(mismatch), "ev-2", NOW);
        assertThat(amountRefused.decision()).isInstanceOf(Refused.class);
        assertThat(amountRefused.reading().derivationRefusal()).isPresent();

        when(payments.applyMove(eq(TX), eq(MoneyStatus.PENDING), eq(MoneyStatus.SUCCEEDED), any(), eq(NOW)))
                .thenReturn(1);
        when(payments.eventFacts(TX)).thenReturn(new EventFacts(USER, "topup", "small", 50_000L, null));
        AnswerApplication applied = applier.apply("momo", Optional.of(success), "ev-3", NOW);
        assertThat(applied.decision()).isInstanceOf(Applied.class);
        assertThat(applied.reading().derived()).contains(MoneyStatus.SUCCEEDED);
        verify(payments).insertHistory(TX, MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, "provider_code:0", "0",
                "ev-3", NOW, NOW);
        verify(publisher).publishEvent(any(PaymentStatusChangedEvent.class));
        verify(reviews, never()).insert(any(), any(), any(), any(), any());

        when(payments.lockByOrderRef("momo", ORDER_REF))
                .thenReturn(Optional.of(new TransactionSnapshot(TX, MoneyStatus.FAILED, 50_000L, null)));
        applier.apply("momo", Optional.of(success), "ev-5", NOW);
        verify(reviews).insert(TX, ReviewReason.PAID_AFTER_CLOSE, success, "ev-5", NOW);
        when(payments.lockByOrderRef("momo", ORDER_REF)).thenReturn(Optional.of(pending));

        when(payments.applyMove(eq(TX), eq(MoneyStatus.PENDING), eq(MoneyStatus.SUCCEEDED), any(), eq(NOW)))
                .thenReturn(0);
        assertThatThrownBy(() -> applier.apply("momo", Optional.of(success), "ev-4", NOW))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void ledgerTelemetryCoversAllBranches() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        LedgerTelemetry telemetry = new LedgerTelemetry(meters);
        ProviderFacts facts = new ProviderFacts("0", "ok", "1", "qr", NOW, "provider");

        telemetry.decided(CB, "momo", new Applied(MoneyStatus.PENDING, MoneyStatus.SUCCEEDED, facts),
                Optional.of(event("0", 50_000L)), TX, Optional.of(MoneyStatus.PENDING));
        telemetry.decided(CB, "momo", new Skipped("duplicate"), Optional.of(event("0", 50_000L)), TX,
                Optional.of(MoneyStatus.SUCCEEDED));
        telemetry.decided(CB, "momo", new Refused("amount_mismatch", true), Optional.of(event("0", 99_000L)),
                TX, Optional.of(MoneyStatus.PENDING));
        telemetry.decided(CB, "momo", new Refused("late", true), Optional.of(event("0", 50_000L)),
                TX, Optional.of(MoneyStatus.SUCCEEDED));
        telemetry.decided(CB, "momo", new Refused("bad_code", false), Optional.of(event("bad code!!", 50_000L)),
                null, Optional.empty());
        telemetry.exhausted(CB, "momo", Optional.of(event("0", 50_000L)));
        telemetry.exhausted(CB, "momo", Optional.of(event("1006", 50_000L)));
        telemetry.exhausted(CB, "momo", Optional.empty());
        telemetry.applyFailed(null, new RuntimeException("boom"));
        telemetry.applyFailed(CB, new RuntimeException("boom"));
        telemetry.pass("worked", Duration.ofMillis(5));

        assertThat(meters.counter("payment.ledger.unapplied_money", "provider", "momo", "reason", "amount_mismatch")
                .count()).isEqualTo(1.0);
        assertThat(meters.counter("payment.ledger.unapplied_money", "provider", "momo", "reason",
                LedgerTelemetry.EXHAUSTED).count()).isEqualTo(1.0);
    }

    @Test
    void ledgerApplierCoversScheduledDecisionsRetryExhaustionAndMarkConflict() {
        CallbackInbox inbox = mock(CallbackInbox.class);
        ProviderAnswerApplier answers = mock(ProviderAnswerApplier.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        LedgerTelemetry telemetry = new LedgerTelemetry(meters);
        PlatformTransactionManager txMgr = mock(PlatformTransactionManager.class);
        when(txMgr.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        LedgerApplier disabled = new LedgerApplier(inbox, answers, telemetry,
                new LedgerApplyProperties(false, Duration.ofSeconds(5), 10), clock, txMgr);
        disabled.scheduled();
        verify(inbox, never()).claimNext(any());

        LedgerApplier applier = new LedgerApplier(inbox, answers, telemetry,
                new LedgerApplyProperties(true, Duration.ofSeconds(5), 4), clock, txMgr);

        Claimed c1 = new Claimed(CB, "momo", "{}", 0);
        PaymentProviderEvent ev = event("0", 50_000L);
        TransactionSnapshot snap = new TransactionSnapshot(TX, MoneyStatus.PENDING, 50_000L, null);
        MoneyReading reading = new MoneyReading(Optional.of(MoneyStatus.SUCCEEDED), Optional.empty(),
                Optional.of(MoneyStatus.SUCCEEDED));

        when(inbox.claimNext(NOW)).thenReturn(Optional.of(c1), Optional.of(c1), Optional.of(c1), Optional.empty());
        when(inbox.readEvent("{}")).thenReturn(Optional.of(ev));
        when(answers.apply(eq("momo"), any(), anyString(), eq(NOW))).thenReturn(
                new AnswerApplication(Optional.of(snap),
                        new Applied(MoneyStatus.PENDING, MoneyStatus.SUCCEEDED,
                                new ProviderFacts("0", "ok", "1", "qr", NOW, "provider")), reading),
                new AnswerApplication(Optional.of(snap), new Skipped("same"), reading),
                new AnswerApplication(Optional.empty(), new Refused("missing", false), reading));
        when(inbox.markDecided(any(), anyString(), anyString(), any(), eq(NOW))).thenReturn(1);

        applier.scheduled();
        assertThat(meters.timer("payment.ledger.apply.pass", "outcome", "worked").count()).isEqualTo(1L);

        when(inbox.claimNext(NOW)).thenReturn(Optional.empty());
        applier.applyPending();
        assertThat(meters.timer("payment.ledger.apply.pass", "outcome", "idle").count()).isEqualTo(1L);

        when(inbox.claimNext(NOW)).thenReturn(Optional.of(c1), Optional.empty());
        when(answers.apply(eq("momo"), any(), anyString(), eq(NOW)))
                .thenThrow(new RuntimeException("transient"));
        applier.applyPending();
        verify(inbox).recordFailedAttempt(eq(CB), any());

        Claimed last = new Claimed(CB, "momo", "{}", 100);
        when(inbox.claimNext(NOW)).thenReturn(Optional.of(last), Optional.empty());
        when(inbox.markDecided(CB, "refused", LedgerTelemetry.EXHAUSTED, null, NOW)).thenReturn(1, 0);
        applier.applyPending();
        when(inbox.claimNext(NOW)).thenReturn(Optional.of(last), Optional.empty());
        applier.applyPending();

        when(inbox.claimNext(NOW)).thenReturn(Optional.of(c1), Optional.empty());
        when(inbox.recordFailedAttempt(eq(CB), any())).thenThrow(new RuntimeException("record fail"));
        applier.applyPending();
        assertThat(meters.timer("payment.ledger.apply.pass", "outcome", "failed").count()).isEqualTo(1L);

        when(inbox.claimNext(NOW)).thenReturn(Optional.of(c1));
        when(answers.apply(eq("momo"), any(), anyString(), eq(NOW))).thenReturn(
                new AnswerApplication(Optional.of(snap), new Skipped("same"), reading));
        when(inbox.markDecided(any(), anyString(), anyString(), any(), eq(NOW))).thenReturn(0);
        when(inbox.recordFailedAttempt(eq(CB), any())).thenReturn(1);
        LedgerApplier one = new LedgerApplier(inbox, answers, telemetry,
                new LedgerApplyProperties(true, Duration.ofSeconds(5), 1), clock, txMgr);
        one.applyPending();
    }

    @SuppressWarnings("unchecked")
    @Test
    void callbackInboxCoversClaimReadMarkAndRecord() throws Exception {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        CallbackInbox inbox = new CallbackInbox(jdbc, validator);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(CB);
        when(rs.getString("provider")).thenReturn("momo");
        when(rs.getString("event")).thenReturn("{}");
        when(rs.getInt("apply_attempts")).thenReturn(2);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(rs, 0)));

        Optional<Claimed> claimed = inbox.claimNext(NOW);
        assertThat(claimed).isPresent();
        assertThat(claimed.get().applyAttempts()).isEqualTo(2);

        String validJson = JsonMapper.builder().build().writeValueAsString(event("0", 50_000L));
        assertThat(inbox.readEvent(validJson)).isPresent();
        assertThat(inbox.readEvent(null)).isEmpty();
        assertThat(inbox.readEvent("null")).isEmpty();
        assertThat(inbox.readEvent("{not json")).isEmpty();
        assertThat(inbox.readEvent("{}")).isEmpty();

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        assertThat(inbox.markDecided(CB, "applied", "ok", TX, NOW)).isEqualTo(1);
        assertThat(inbox.recordFailedAttempt(CB, NOW.plusSeconds(10))).isEqualTo(1);
    }
}
