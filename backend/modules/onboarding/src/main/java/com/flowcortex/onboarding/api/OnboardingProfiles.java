package com.flowcortex.onboarding.api;

import java.util.Optional;
import java.util.UUID;

/** Read-only view of a member's stored onboarding answers, for modules that must not touch onboarding tables. */
public interface OnboardingProfiles {

    /** The member's stored answers; empty when the member has no onboarding row. Ignores the onboarding switch. */
    Optional<OnboardingProfile> find(UUID userId);
}
