package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.PlanTimeSkippedEvent;
import com.flowcortex.billing.plan.PlanPeriodRepository.Period;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves a member's own plan periods earlier, so the last days and the end of a period can be tried without
 * waiting. The clock, the orders and other members stay as they are.
 */
@Service
public class PlanTimeSkip {

    private static final Logger LOG = LoggerFactory.getLogger(PlanTimeSkip.class);

    private final PlanPeriodRepository periods;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PlanTimeSkip(PlanPeriodRepository periods, ApplicationEventPublisher events, Clock clock) {
        this.periods = periods;
        this.events = events;
        this.clock = clock;
    }

    /** Where the running period is moved to. */
    public enum Target {
        RENEWAL_WINDOW, PERIOD_END
    }

    public enum Result {
        MOVED, NO_RUNNING_PLAN, ALREADY_IN_RENEWAL_WINDOW
    }

    /** Moves the running period, and the next one with it, by the same length. */
    @Transactional
    public Result skip(UUID member, Target target) {
        periods.lockMember(member);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        List<Period> unended = periods.unended(member, now);
        if (unended.isEmpty()) {
            return Result.NO_RUNNING_PLAN;
        }
        Instant endsAt = unended.getFirst().endsAt();
        if (target == Target.RENEWAL_WINDOW && !now.isBefore(RenewalWindow.opensAt(endsAt))) {
            return Result.ALREADY_IN_RENEWAL_WINDOW;
        }
        // Positive: a window not open yet means more than the window's days are left.
        Duration length = Duration.between(
                target == Target.PERIOD_END ? now : now.plus(Duration.ofDays(RenewalWindow.DAYS)), endsAt);
        for (Period period : unended) {
            periods.move(period.id(), period.startedAt().minus(length), period.endsAt().minus(length));
        }
        events.publishEvent(new PlanTimeSkippedEvent(member, now));
        LOG.info("Plan: outcome=time_skipped userId={} target={} length={}", member, target, length);
        return Result.MOVED;
    }
}
