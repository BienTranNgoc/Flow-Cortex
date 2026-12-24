package com.flowcortex.billing.plan;

import com.flowcortex.billing.api.PlanTimeSkippedEvent;
import com.flowcortex.jobs.api.PublicationRetryPolicy;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * As for a started plan: eight attempts, the next one a minute doubling up to an hour after the previous began.
 * Giving up loses nothing, as the plan credit job reaches the same wallet, so it is not critical.
 */
@Component
class PlanTimeSkippedRetryPolicy implements PublicationRetryPolicy {

    private static final int MAX_ATTEMPTS = 8;
    private static final Duration FIRST_DELAY = Duration.ofMinutes(1);
    private static final Duration LONGEST_DELAY = Duration.ofMinutes(60);
    private static final int MAX_DOUBLINGS = 6;

    @Override
    public Class<?> eventType() {
        return PlanTimeSkippedEvent.class;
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
}
