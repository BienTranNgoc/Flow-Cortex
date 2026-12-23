package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.PlanStartedEvent;
import com.flowcortex.jobs.api.PublicationRetryPolicy;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Eight attempts in all, the next one a minute doubling up to an hour after the previous began, as for a payment
 * status change. Giving up loses the credits of a paid plan, so it is critical.
 */
@Component
class PlanStartedRetryPolicy implements PublicationRetryPolicy {

    private static final int MAX_ATTEMPTS = 8;
    private static final Duration FIRST_DELAY = Duration.ofMinutes(1);
    private static final Duration LONGEST_DELAY = Duration.ofMinutes(60);
    private static final int MAX_DOUBLINGS = 6;

    @Override
    public Class<?> eventType() {
        return PlanStartedEvent.class;
    }

    @Override
    public int maxAttempts() {
        return MAX_ATTEMPTS;
    }

    @Override
    public Duration delayAfter(int attempts) {
        int doublings = Math.min(Math.max(attempts, 1) - 1, MAX_DOUBLINGS);
        Duration delay = FIRST_DELAY.multipliedBy(1L << doublings);
        return delay.compareTo(LONGEST_DELAY) > 0 ? LONGEST_DELAY : delay;
    }

    @Override
    public boolean critical() {
        return true;
    }

    @Override
    public String describe(Object event) {
        PlanStartedEvent started = (PlanStartedEvent) event;
        return "payment=" + started.paymentId() + " tier=" + started.tierId();
    }
}
