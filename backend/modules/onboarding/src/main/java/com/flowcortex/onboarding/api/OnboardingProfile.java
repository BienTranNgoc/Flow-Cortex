package com.flowcortex.onboarding.api;

import java.time.Instant;
import java.util.List;

/**
 * The onboarding answers other modules may read. A scalar is {@code null} when unanswered; a list is
 * empty when unanswered. {@code completedAt} is {@code null} until the member finished the quiz.
 */
public record OnboardingProfile(
        String aiLevel,
        List<String> industries,
        List<String> contentTypes,
        String usageType,
        Instant completedAt) {
}
