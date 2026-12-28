package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;
import org.junit.jupiter.api.Test;

class MarketplaceStepTypeCatalogueTest {

    @Test
    void combinesRegisteredEngineTypesAndHumanStepTypes() {
        StepExecutorRegistry registry = mock(StepExecutorRegistry.class);
        when(registry.knownTypes()).thenReturn(Set.of("llm_text", "tts"));

        MarketplaceStepTypeCatalogue catalogue = new MarketplaceStepTypeCatalogue(registry);
        Set<String> types = catalogue.types();

        assertThat(types).contains("llm_text", "tts");
        assertThat(types).containsAll(HumanSteps.TYPES);
    }

    @Test
    void aTypeNoWorkflowMayNameIsLeftOut() {
        StepExecutorRegistry registry = mock(StepExecutorRegistry.class);
        when(registry.knownTypes()).thenReturn(Set.of("tts", "hear_speech", "clip_frames"));

        assertThat(new MarketplaceStepTypeCatalogue(registry).types()).contains("tts")
                .doesNotContain("hear_speech", "clip_frames");
    }
}
