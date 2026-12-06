package com.flowcortex.onboarding.application;

import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import com.flowcortex.onboarding.domain.StoredAnswers;
import com.flowcortex.onboarding.infrastructure.OnboardingRecord;
import com.flowcortex.onboarding.infrastructure.OnboardingRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Stored answers are facts whether or not the onboarding journey is open, so the switch is not
 * consulted here. Purposes and source are left out of the profile on purpose.
 */
@Component
public class OnboardingProfilesImpl implements OnboardingProfiles {

    private final OnboardingRepository repository;

    OnboardingProfilesImpl(OnboardingRepository repository) {
        this.repository = repository;
    }

    @Override
    public Optional<OnboardingProfile> find(UUID userId) {
        return repository.find(userId).map(OnboardingProfilesImpl::profile);
    }

    private static OnboardingProfile profile(OnboardingRecord record) {
        StoredAnswers answers = record.answers();
        return new OnboardingProfile(answers.aiLevel(), list(answers.industries()), list(answers.contentTypes()),
                answers.usageType(), record.completedAt());
    }

    private static List<String> list(List<String> values) {
        return values == null ? List.of() : List.copyOf(values);
    }
}
