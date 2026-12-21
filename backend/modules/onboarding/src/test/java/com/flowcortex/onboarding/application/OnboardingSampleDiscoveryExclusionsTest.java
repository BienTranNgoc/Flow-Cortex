package com.flowcortex.onboarding.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.domain.StoredSample;
import com.flowcortex.onboarding.infrastructure.OnboardingSampleRepository;
import com.flowcortex.onboarding.infrastructure.OnboardingSampleRepository.Row;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OnboardingSampleDiscoveryExclusionsTest {

    @Test
    void returnsEmptyWhenNoSampleIsConfigured() {
        OnboardingSampleRepository repository = mock(OnboardingSampleRepository.class);
        when(repository.read()).thenReturn(new Row(null, null, Instant.EPOCH));

        OnboardingSampleDiscoveryExclusions exclusions = new OnboardingSampleDiscoveryExclusions(repository);

        assertThat(exclusions.workflowIds()).isEmpty();
    }

    @Test
    void returnsConfiguredSampleWorkflowId() {
        UUID workflowId = UUID.randomUUID();
        OnboardingSampleRepository repository = mock(OnboardingSampleRepository.class);
        when(repository.read()).thenReturn(new Row(new StoredSample(workflowId, "input", "en"), null, Instant.EPOCH));

        OnboardingSampleDiscoveryExclusions exclusions = new OnboardingSampleDiscoveryExclusions(repository);

        assertThat(exclusions.workflowIds()).containsExactly(workflowId);
    }
}
