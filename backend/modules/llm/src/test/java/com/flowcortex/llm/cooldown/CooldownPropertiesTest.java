package com.flowcortex.llm.cooldown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class CooldownPropertiesTest {

    private static final Duration FIVE = Duration.ofSeconds(5);
    private static final Duration SIXTY = Duration.ofSeconds(60);
    private static final Duration QUARTER_SECOND = Duration.ofMillis(250);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CooldownProperties.class)
    static class Binding {
    }

    @Test
    void defaultsAreThreeFiveSecondsSixtySecondsTwoHundredFiftyMillis() {
        CooldownProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("flowcortex.llm.cooldown", CooldownProperties.class);

        assertThat(bound.enabled()).isTrue();
        assertThat(bound.failureThreshold()).isEqualTo(3);
        assertThat(bound.failureWindow()).isEqualTo(FIVE);
        assertThat(bound.duration()).isEqualTo(SIXTY);
        assertThat(bound.storeTimeout()).isEqualTo(QUARTER_SECOND);
    }

    @Test
    void aThresholdBelowOneFailsNamingTheKey() {
        assertThatThrownBy(() -> new CooldownProperties(true, 0, FIVE, SIXTY, QUARTER_SECOND))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.llm.cooldown.failure-threshold");
    }

    @Test
    void aNonPositiveWindowOrDurationFailsNamingTheKey() {
        assertThatThrownBy(() -> new CooldownProperties(true, 3, Duration.ZERO, SIXTY, QUARTER_SECOND))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.llm.cooldown.failure-window");
        assertThatThrownBy(() -> new CooldownProperties(true, 3, FIVE, Duration.ofSeconds(-1), QUARTER_SECOND))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.llm.cooldown.duration");
    }

    @Test
    void aStoreTimeoutUnderTwoHundredFiftyMillisFailsNamingTheKey() {
        assertThatThrownBy(() -> new CooldownProperties(true, 3, FIVE, SIXTY, Duration.ofMillis(249)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.llm.cooldown.store-timeout");
        assertThat(new CooldownProperties(true, 3, FIVE, SIXTY, QUARTER_SECOND).storeTimeout())
                .isEqualTo(QUARTER_SECOND);
    }

    @Test
    void startupFailsNamingTheKeyWhenTheStoreTimeoutIsBelowThePoolMinimum() {
        new ApplicationContextRunner()
                .withUserConfiguration(Binding.class)
                .withPropertyValues("flowcortex.llm.cooldown.store-timeout=100ms")
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining(
                        "flowcortex.llm.cooldown.store-timeout"));
    }
}
