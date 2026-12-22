package com.flowcortex.cvcheck.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What a member may spend on the CV check endpoints: the kill switch, a per-minute budget, a daily quota per
 * capability and the credits of the capability. A call is admitted ({@link #requireEnabled}, {@link #acquireMinute}),
 * validated by the caller, and only then charged, so a request refused for its content costs nothing. A day ends at
 * 00:00 Asia/Ho_Chi_Minh.
 */
@Component
public class CvCheckMetering {

    static final ZoneId DAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private static final String CHARGE = "INSERT INTO cv_check_quota_usage (subject_key, day, count) VALUES (?, ?, 1) "
            + "ON CONFLICT (subject_key, day) DO UPDATE SET count = cv_check_quota_usage.count + 1 "
            + "WHERE cv_check_quota_usage.count < ? RETURNING count";

    /** What a call is priced and counted as. */
    public enum Capability {
        CHECK("evaluate_cv"),
        JOBS("recommend_jobs");

        private final String stepType;

        Capability(String stepType) {
            this.stepType = stepType;
        }
    }

    /** One charged call: what to give back if it delivers nothing. */
    public record Charge(UUID userId, Capability capability, UUID chargeId, LocalDate day) {
    }

    private final CvCheckProperties properties;
    private final RateLimiter minute;
    private final JdbcTemplate jdbc;
    private final CreditAccounts credits;
    private final Clock clock;

    CvCheckMetering(CvCheckProperties properties, RateLimiters limiters, JdbcTemplate jdbc, CreditAccounts credits,
            Clock clock) {
        this.properties = properties;
        this.minute = limiters.named(CvCheckConfig.MEMBER_MINUTE);
        this.jdbc = jdbc;
        this.credits = credits;
        this.clock = clock;
    }

    /** @throws CvCheckProblem 503 {@code cv-check-disabled} while the kill switch is off */
    public void requireEnabled() {
        if (!properties.enabled()) {
            throw CvCheckProblem.disabled();
        }
    }

    /** Takes one call from the member's per-minute budget. @throws CvCheckProblem 429 {@code cv-check-rate-limited} */
    public void acquireMinute(UUID userId) {
        minute.tryAcquire(userId.toString()).ifPresent(wait -> {
            throw CvCheckProblem.rateLimited(wait);
        });
    }

    /**
     * Counts one call against the member's daily quota, then charges its credits; a refused charge leaves nothing
     * counted.
     *
     * @throws CvCheckProblem 429 {@code cv-check-quota} when the day's quota is spent
     * @throws InsufficientCreditsException 402 when the wallet does not cover the capability
     */
    public Charge charge(UUID userId, Capability capability) {
        LocalDate day = LocalDate.now(clock.withZone(DAY_ZONE));
        int limit = capability == Capability.CHECK ? properties.checkPerDay() : properties.jobsPerDay();
        if (jdbc.queryForList(CHARGE, Integer.class, quotaKey(userId, capability), day, limit).isEmpty()) {
            Instant resetsAt = day.plusDays(1).atStartOfDay(DAY_ZONE).toInstant();
            throw CvCheckProblem.quotaExhausted(resetsAt, Instant.now(clock));
        }
        Charge charge = new Charge(userId, capability, UUID.randomUUID(), day);
        try {
            if (!credits.debitForStep(userId, charge.chargeId(), charge.chargeId(), (short) 1, capability.stepType)) {
                throw new InsufficientCreditsException(credits.balance(userId),
                        credits.estimate(List.of(capability.stepType)));
            }
        } catch (RuntimeException e) {
            refundQuota(charge);
            throw e;
        }
        return charge;
    }

    /** Gives back the credits and the quota of a call that failed for a reason on our side. */
    public void refund(Charge charge) {
        refundCredits(charge);
        refundQuota(charge);
    }

    /** Gives back the credits of a call that delivered nothing; the quota stays counted. */
    public void refundCredits(Charge charge) {
        credits.refundStep(charge.chargeId(), charge.chargeId(), (short) 1, null);
    }

    /** Counts one report translation against the member's daily cap; costs no credits. */
    public LocalDate acquireTranslateQuota(UUID userId) {
        LocalDate day = LocalDate.now(clock.withZone(DAY_ZONE));
        if (jdbc.queryForList(CHARGE, Integer.class, translateQuotaKey(userId), day, properties.translatePerDay())
                .isEmpty()) {
            Instant resetsAt = day.plusDays(1).atStartOfDay(DAY_ZONE).toInstant();
            throw CvCheckProblem.quotaExhausted(resetsAt, Instant.now(clock));
        }
        return day;
    }

    /** Gives back the daily translation quota slot after an upstream outage or failure. */
    public void refundTranslateQuota(UUID userId, LocalDate day) {
        jdbc.update("UPDATE cv_check_quota_usage SET count = count - 1 WHERE subject_key = ? AND day = ? AND count > 0",
                translateQuotaKey(userId), day);
    }

    private void refundQuota(Charge charge) {
        jdbc.update("UPDATE cv_check_quota_usage SET count = count - 1 WHERE subject_key = ? AND day = ? AND count > 0",
                quotaKey(charge.userId(), charge.capability()), charge.day());
    }

    private static String quotaKey(UUID userId, Capability capability) {
        return capability.name().toLowerCase(Locale.ROOT) + ":" + userId;
    }

    private static String translateQuotaKey(UUID userId) {
        return "translate:" + userId;
    }
}
