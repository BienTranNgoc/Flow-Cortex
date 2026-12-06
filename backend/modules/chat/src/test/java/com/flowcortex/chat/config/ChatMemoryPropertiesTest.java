package com.flowcortex.chat.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class ChatMemoryPropertiesTest {

    private static ChatMemoryProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("flowcortex.chat.memory", ChatMemoryProperties.class);
    }

    @Test
    void anEmptyConfigurationIsOffWithEveryDefault() {
        ChatMemoryProperties bound = bind(Map.of());

        assertThat(bound.enabled()).isFalse();
        assertThat(bound.debounce()).isEqualTo(Duration.ofMinutes(5));
        assertThat(bound.lease()).isEqualTo(Duration.ofMinutes(5));
        assertThat(bound.poll()).isEqualTo(Duration.ofSeconds(30));
        assertThat(bound.workers()).isEqualTo(2);
        assertThat(bound.maxFacts()).isEqualTo(100);
        assertThat(bound.factsPerTurn()).isEqualTo(50);
    }

    @Test
    void factsPerTurnAboveMaxFactsIsRefused() {
        assertThatThrownBy(() -> bind(Map.of(
                "flowcortex.chat.memory.max-facts", "10",
                "flowcortex.chat.memory.facts-per-turn", "11")))
                .rootCause().hasMessageContaining("facts-per-turn");
    }

    @Test
    void aLeaseBelowTwoMinutesIsRefused() {
        assertThatThrownBy(() -> bind(Map.of("flowcortex.chat.memory.lease", "119s")))
                .rootCause().hasMessageContaining("lease");
    }

    @Test
    void noWorkersIsRefused() {
        assertThatThrownBy(() -> bind(Map.of("flowcortex.chat.memory.workers", "0")))
                .rootCause().hasMessageContaining("workers");
    }
}
