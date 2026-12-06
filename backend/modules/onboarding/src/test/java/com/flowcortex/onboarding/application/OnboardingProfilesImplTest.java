package com.flowcortex.onboarding.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.domain.StoredAnswers;
import com.flowcortex.onboarding.infrastructure.OnboardingRecord;
import com.flowcortex.onboarding.infrastructure.OnboardingRepository;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OnboardingProfilesImplTest {

    private static final Instant DONE = Instant.parse("2026-11-10T09:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private OnboardingRepository repository;
    private OnboardingProfilesImpl profiles;

    @BeforeEach
    void setUp() {
        repository = mock(OnboardingRepository.class);
        profiles = new OnboardingProfilesImpl(repository);
    }

    private static OnboardingRecord record(StoredAnswers answers, Instant completedAt) {
        OnboardingRecord empty = OnboardingRecord.empty();
        return new OnboardingRecord(answers, completedAt, empty.progress(), empty.builderState(), null);
    }

    @Test
    void noRecordIsEmpty() {
        when(repository.find(userId)).thenReturn(Optional.empty());

        assertThat(profiles.find(userId)).isEmpty();
    }

    @Test
    void aRecordMapsTheAnswersChatUses() {
        StoredAnswers answers = new StoredAnswers(List.of("grow"), "friend", "intermediate",
                List.of("retail", "other"), List.of("video", "image"), "business");
        when(repository.find(userId)).thenReturn(Optional.of(record(answers, DONE)));

        OnboardingProfile profile = profiles.find(userId).orElseThrow();

        assertThat(profile.aiLevel()).isEqualTo("intermediate");
        assertThat(profile.industries()).containsExactly("retail", "other");
        assertThat(profile.contentTypes()).containsExactly("video", "image");
        assertThat(profile.usageType()).isEqualTo("business");
        assertThat(profile.completedAt()).isEqualTo(DONE);
    }

    @Test
    void theProfileNeverExposesPurposesOrSource() {
        assertThat(Arrays.stream(OnboardingProfile.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("aiLevel", "industries", "contentTypes", "usageType", "completedAt");
    }

    @Test
    void anUnansweredRecordMapsToNullScalarsAndEmptyLists() {
        when(repository.find(userId)).thenReturn(Optional.of(record(StoredAnswers.empty(), null)));

        OnboardingProfile profile = profiles.find(userId).orElseThrow();

        assertThat(profile.aiLevel()).isNull();
        assertThat(profile.usageType()).isNull();
        assertThat(profile.completedAt()).isNull();
        assertThat(profile.industries()).isEmpty();
        assertThat(profile.contentTypes()).isEmpty();
    }

    @Test
    void theOnboardingSwitchIsNotAnInputOfTheRead() {
        assertThat(OnboardingProfilesImpl.class.getDeclaredConstructors())
                .singleElement()
                .satisfies(constructor -> assertThat(constructor.getParameterTypes())
                        .containsExactly(OnboardingRepository.class));
    }
}
