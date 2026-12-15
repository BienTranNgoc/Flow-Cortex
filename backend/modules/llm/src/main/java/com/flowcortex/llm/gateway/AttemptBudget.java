package com.flowcortex.llm.gateway;

import java.time.Duration;
import java.util.Optional;

/**
 * How much of a call's deadline a request may take. Every figure keeps {@link #MARGIN} back for the
 * caller's own work after the call, and nothing starts with under {@link #MINIMUM} left, since a request
 * that short cannot finish. A {@code null} deadline means the call has none and only the slot's own
 * timeouts apply.
 */
public final class AttemptBudget {

    /** Kept back so the caller can still use the answer when the call ends at its deadline. */
    static final Duration MARGIN = Duration.ofMillis(300);

    /** The least time a request is worth starting with. */
    static final Duration MINIMUM = Duration.ofSeconds(1);

    private AttemptBudget() {
    }

    /** The time one attempt may take, or empty when too little is left to start one. */
    public static Optional<Duration> attempt(Duration callTimeout, Duration deadline, Duration elapsed) {
        if (deadline == null) {
            return Optional.of(callTimeout);
        }
        return timeLeft(deadline, elapsed).map(left -> left.compareTo(callTimeout) < 0 ? left : callTimeout);
    }

    /** Whether waiting {@code wait} still leaves time for the attempt after it. */
    public static boolean waitFits(Duration wait, Duration deadline, Duration elapsed) {
        if (deadline == null) {
            return true;
        }
        return timeLeft(deadline, elapsed).filter(left -> left.minus(wait).compareTo(MINIMUM) >= 0).isPresent();
    }

    /** What is left of {@code deadline} less the margin, or empty when that is under the minimum. */
    public static Optional<Duration> timeLeft(Duration deadline, Duration elapsed) {
        Duration left = deadline.minus(elapsed).minus(MARGIN);
        return left.compareTo(MINIMUM) < 0 ? Optional.empty() : Optional.of(left);
    }

    /** Whether the attempt had its whole call timeout, so a failure to answer in it says something of the model. */
    public static boolean fullAttempt(Duration budget, Duration callTimeout) {
        return budget.compareTo(callTimeout) == 0;
    }
}
