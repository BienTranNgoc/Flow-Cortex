package com.flowcortex.billing.reconcile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.ledger.MoneyStatus;
import com.flowcortex.billing.reconcile.ReconcileRepository.AskedPayment;
import com.flowcortex.billing.reconcile.ReconcileRepository.DriftRecord;
import com.flowcortex.billing.reconcile.ReconcileRepository.DueRow;
import com.flowcortex.billing.reconcile.ReconcileRepository.Measurement;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class ReconcileRepositoryAndJobsTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID ID = UUID.randomUUID();
    private static final UUID TX = UUID.randomUUID();

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ReconcileRepository repo = new ReconcileRepository(jdbc);

    @SuppressWarnings("unchecked")
    @Test
    void repositoryCoversAllQueriesAndUpdates() throws Exception {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1, 0, 1, 0, 1, 1, 0, 1, 1, 0, 1, 1);

        assertThat(repo.enrolDue(Duration.ofMinutes(5), NOW)).isEqualTo(1);
        assertThat(repo.advance(ID, 1, NOW, NOW.plusSeconds(60), "pending", NOW)).isFalse();
        assertThat(repo.advance(ID, 1, NOW, NOW.plusSeconds(60), "pending", NOW)).isTrue();
        assertThat(repo.defer(ID, NOW.plusSeconds(60), "deferred", NOW)).isFalse();
        assertThat(repo.defer(ID, NOW.plusSeconds(60), "deferred", NOW)).isTrue();
        assertThat(repo.resolve(ID, "settled", true, NOW)).isTrue();
        assertThat(repo.resolve(ID, "settled", false, NOW)).isFalse();
        assertThat(repo.escalate(ID, "exhausted", "pending", true, NOW)).isTrue();
        assertThat(repo.escalate(ID, "exhausted", "pending", false, NOW)).isTrue();

        DriftRecord drift = new DriftRecord(TX, DriftClass.AMOUNT_MISMATCH, "ageing", "momo", "pending",
                "succeeded", "0", 50_000L, 60_000L, "ev-1", "escalated", true, NOW);
        assertThat(repo.insertDrift(drift)).isFalse();
        assertThat(repo.insertDrift(drift)).isTrue();

        repo.markChecked(TX, NOW);
        repo.escalateForDaily(TX, NOW.minusSeconds(100), NOW);

        ResultSet dueRs = mock(ResultSet.class);
        when(dueRs.getObject("id", UUID.class)).thenReturn(ID);
        when(dueRs.getObject("transaction_id", UUID.class)).thenReturn(TX);
        when(dueRs.getInt("attempts")).thenReturn(2);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(dueRs, 0)));
        List<DueRow> due = repo.due(NOW, 10);
        assertThat(due).containsExactly(new DueRow(ID, TX, 2));

        assertThat(repo.dailyCandidates(Duration.ofMinutes(5), NOW, Set.of(), 10)).isEmpty();

        ResultSet askedRs = mock(ResultSet.class);
        when(askedRs.getObject("id", UUID.class)).thenReturn(TX);
        when(askedRs.getString("provider")).thenReturn("momo");
        when(askedRs.getString("order_ref")).thenReturn("fc_0123456789abcdef0123456789abcdef");
        when(askedRs.getString("status")).thenReturn("pending");
        when(askedRs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(askedRs.getLong("amount_vnd")).thenReturn(50_000L);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(askedRs, 0)));

        assertThat(repo.findForAsking(TX)).contains(new AskedPayment(TX, "momo",
                "fc_0123456789abcdef0123456789abcdef", MoneyStatus.PENDING, NOW, 50_000L));
        assertThat(repo.dailyCandidates(Duration.ofMinutes(5), NOW, Set.of("momo"), 10)).hasSize(1);

        when(askedRs.getString("status")).thenReturn("bad_status");
        assertThatThrownBy(() -> repo.findForAsking(TX)).isInstanceOf(IllegalStateException.class);

        ResultSet lockRs = mock(ResultSet.class);
        when(lockRs.getObject("id", UUID.class)).thenReturn(TX);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(lockRs, 0)));
        repo.lockPayment(TX);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(true, false);
        assertThat(repo.hasOpenRow(TX)).isTrue();
        assertThat(repo.hasOpenRow(TX)).isFalse();

        ResultSet measRs = mock(ResultSet.class);
        when(measRs.getLong("unresolved")).thenReturn(3L);
        when(measRs.getLong("oldest")).thenReturn(120L);
        when(measRs.getLong("escalated")).thenReturn(1L);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> ((RowMapper<?>) inv.getArgument(2)).mapRow(measRs, 0));
        Measurement m = repo.measure(Duration.ofMinutes(5), NOW);
        assertThat(m).isEqualTo(new Measurement(3L, 120L, 1L));
    }

    @Test
    void reconcileJobsAndTelemetryGaugesWork() {
        PaymentReconciler reconciler = mock(PaymentReconciler.class);
        ReconcileProperties props = new ReconcileProperties(null, null, null);
        DailyReconcileJob daily = new DailyReconcileJob(reconciler, props);
        AgeingReconcileJob ageing = new AgeingReconcileJob(reconciler, props);

        assertThat(daily.name()).isEqualTo("billing.payment-reconcile-daily");
        assertThat(daily.interval()).isEqualTo(props.daily().interval());
        assertThat(daily.lease()).isEqualTo(Duration.ofMinutes(5));
        daily.run();
        verify(reconciler).dailyTick();

        assertThat(ageing.name()).isEqualTo("billing.payment-reconcile-ageing");
        assertThat(ageing.interval()).isEqualTo(props.ageing().interval());
        assertThat(ageing.lease()).isEqualTo(Duration.ofMinutes(5));
        ageing.run();
        verify(reconciler).ageingTick();

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ReconcileTelemetry telemetry = new ReconcileTelemetry(meters);
        telemetry.measured(new Measurement(5L, 90L, 2L));
        assertThat(meters.get("payment.reconcile.unresolved").gauge().value()).isEqualTo(5.0);
        assertThat(meters.get("payment.reconcile.unresolved.oldest_age_seconds").gauge().value()).isEqualTo(90.0);
        assertThat(meters.get("payment.reconcile.escalated").gauge().value()).isEqualTo(2.0);
        telemetry.measureFailed(new RuntimeException("err"));
        telemetry.passFailed("ageing", new RuntimeException("err"));
    }
}
