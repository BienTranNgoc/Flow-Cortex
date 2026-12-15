package com.flowcortex.chat.personal;

import java.time.Instant;
import java.util.Optional;

/**
 * The member's stage, decided in one order: a completed run is {@code RETURNING} whatever the onboarding read
 * gave; otherwise an unreadable input leaves the stage {@code NEUTRAL}; otherwise a completed onboarding quiz is
 * {@code ACTIVATING} and anything else {@code NEW}. Pure.
 */
final class StageRule {

    private StageRule() {
    }

    static Stage classify(Read<Boolean> hasCompletedRun, Read<Optional<Instant>> onboardingCompletedAt) {
        if (hasCompletedRun.readable() && Boolean.TRUE.equals(hasCompletedRun.value())) {
            return Stage.RETURNING;
        }
        if (!hasCompletedRun.readable() || !onboardingCompletedAt.readable()) {
            return Stage.NEUTRAL;
        }
        return onboardingCompletedAt.value().isPresent() ? Stage.ACTIVATING : Stage.NEW;
    }
}
