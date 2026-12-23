package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.cvcheck.application.CvCheckMetering.Capability;
import com.flowcortex.cvcheck.application.CvCheckMetering.Charge;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

class CvCheckMeteringTest {

    private static final Instant NOW = Instant.parse("2026-11-27T20:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final UUID member = UUID.randomUUID();
    private final QuotaTable quota = new QuotaTable();

    private CvCheckMetering metering(boolean enabled, int perMinute, int checkPerDay) {
        return metering(enabled, perMinute, checkPerDay, 30);
    }

    private CvCheckMetering metering(boolean enabled, int perMinute, int checkPerDay, int translatePerDay) {
        CvCheckProperties properties = new CvCheckProperties(enabled, perMinute, checkPerDay, 2, translatePerDay,
                false);
        RateLimiters limiters = new RateLimiters(List.of(CvCheckConfig.definition(properties)),
                new InMemoryRateLimitStore(clock), new RateLimitTelemetry(new SimpleMeterRegistry(), clock));
        return new CvCheckMetering(properties, limiters, quota, credits, clock);
    }

    /** The conditional upsert and the refund of {@code cv_check_quota_usage}, kept in a map. */
    private static final class QuotaTable extends JdbcTemplate {

        final Map<String, Integer> counts = new HashMap<>();

        @Override
        @SuppressWarnings("unchecked")
        public <T> List<T> queryForList(String sql, Class<T> elementType, Object... args) {
            String key = args[0] + "@" + args[1];
            int count = counts.getOrDefault(key, 0);
            if (count >= (int) args[2]) {
                return List.of();
            }
            counts.put(key, count + 1);
            return (List<T>) List.of(count + 1);
        }

        @Override
        public int update(String sql, Object... args) {
            counts.computeIfPresent(args[0] + "@" + args[1], (key, count) -> Math.max(0, count - 1));
            return 1;
        }

        int used(UUID user, Capability capability, LocalDate day) {
            return counts.getOrDefault(capability.name().toLowerCase() + ":" + user + "@" + day, 0);
        }
    }

    @Test
    void theKillSwitchRefusesWith503() {
        assertThatThrownBy(() -> metering(false, 6, 20).requireEnabled())
                .isInstanceOfSatisfying(CvCheckProblem.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getReason()).isEqualTo("cv-check-disabled");
                });
    }

    @Test
    void aMemberOverThePerMinuteBudgetIsRefusedWith429AndRetryAfter() {
        CvCheckMetering metering = metering(true, 2, 20);
        metering.acquireMinute(member);
        metering.acquireMinute(member);

        assertThatThrownBy(() -> metering.acquireMinute(member)).isInstanceOfSatisfying(CvCheckProblem.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(e.getReason()).isEqualTo("cv-check-rate-limited");
            assertThat(e.getHeaders().getFirst("Retry-After")).isNotNull();
        });
        metering.acquireMinute(UUID.randomUUID());
    }

    @Test
    void theDailyQuotaIsPerMemberAndCapabilityAndTheRefusalNamesMidnightInHoChiMinh() {
        CvCheckMetering metering = metering(true, 6, 1);
        when(credits.debitForStep(any(), any(), any(), anyShort(), anyString())).thenReturn(true);
        metering.charge(member, Capability.CHECK);

        assertThatThrownBy(() -> metering.charge(member, Capability.CHECK)).isInstanceOfSatisfying(
                CvCheckProblem.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.getReason()).isEqualTo("cv-check-quota");
                    // 20:00Z is 03:00 on 28 Nov in Ho Chi Minh; the day ends 21 hours later
                    assertThat(e.getHeaders().getFirst("Retry-After")).isEqualTo("75600");
                });
        metering.charge(member, Capability.JOBS);
        metering.charge(UUID.randomUUID(), Capability.CHECK);
        verify(credits, never()).refundStep(any(), any(), anyShort(), any());
    }

    @Test
    void aChargeDebitsTheCapabilityAndCountsTheCall() {
        when(credits.debitForStep(eq(member), any(), any(), eq((short) 1), eq("evaluate_cv"))).thenReturn(true);

        Charge charge = metering(true, 6, 20).charge(member, Capability.CHECK);

        assertThat(charge.day()).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(quota.used(member, Capability.CHECK, charge.day())).isEqualTo(1);
        verify(credits).debitForStep(member, charge.chargeId(), charge.chargeId(), (short) 1, "evaluate_cv");
    }

    @Test
    void aMemberWhoCannotPayIsRefusedWith402AndTheCallIsNotCounted() {
        when(credits.debitForStep(any(), any(), any(), anyShort(), eq("recommend_jobs"))).thenReturn(false);
        when(credits.balance(member)).thenReturn(0L);
        when(credits.estimate(List.of("recommend_jobs"))).thenReturn(1L);

        assertThatThrownBy(() -> metering(true, 6, 20).charge(member, Capability.JOBS))
                .isInstanceOfSatisfying(InsufficientCreditsException.class, e -> {
                    assertThat(e.balance()).isZero();
                    assertThat(e.required()).isEqualTo(1);
                });
        assertThat(quota.used(member, Capability.JOBS, LocalDate.of(2026, 11, 28))).isZero();
    }

    @Test
    void aPricingFailureLeavesTheCallUncounted() {
        when(credits.debitForStep(any(), any(), any(), anyShort(), anyString()))
                .thenThrow(new IllegalStateException("No price"));

        assertThatThrownBy(() -> metering(true, 6, 20).charge(member, Capability.CHECK))
                .isInstanceOf(IllegalStateException.class);
        assertThat(quota.used(member, Capability.CHECK, LocalDate.of(2026, 11, 28))).isZero();
    }

    @Test
    void refundGivesBackCreditsAndQuotaWhileRefundCreditsKeepsTheQuota() {
        when(credits.debitForStep(any(), any(), any(), anyShort(), anyString())).thenReturn(true);
        CvCheckMetering metering = metering(true, 6, 20);
        LocalDate day = LocalDate.of(2026, 11, 28);

        Charge kept = metering.charge(member, Capability.CHECK);
        metering.refundCredits(kept);
        assertThat(quota.used(member, Capability.CHECK, day)).isEqualTo(1);
        verify(credits).refundStep(kept.chargeId(), kept.chargeId(), (short) 1, null);

        Charge failed = metering.charge(member, Capability.CHECK);
        metering.refund(failed);
        assertThat(quota.used(member, Capability.CHECK, day)).isEqualTo(1);
        verify(credits).refundStep(failed.chargeId(), failed.chargeId(), (short) 1, null);
    }

    @Test
    void theDailyTranslateQuotaCapsTranslationsPerMemberAndRefundsOnOutage() {
        CvCheckMetering metering = metering(true, 6, 20, 2);
        LocalDate day1 = metering.acquireTranslateQuota(member);
        LocalDate day2 = metering.acquireTranslateQuota(member);
        assertThat(day1).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(day2).isEqualTo(day1);

        assertThatThrownBy(() -> metering.acquireTranslateQuota(member))
                .isInstanceOfSatisfying(CvCheckProblem.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.getReason()).isEqualTo("cv-check-quota");
                    assertThat(e.getHeaders().getFirst("Retry-After")).isEqualTo("75600");
                });

        metering.refundTranslateQuota(member, day2);
        assertThat(metering.acquireTranslateQuota(member)).isEqualTo(day1);
        verify(credits, never()).debitForStep(any(), any(), any(), anyShort(), anyString());
    }
}
