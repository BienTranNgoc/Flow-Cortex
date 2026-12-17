package com.flowcortex.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RateLimitDefinitionAndKeysTest {

    @Test
    void rejectsInvalidDefinitionParameters() {
        assertThatThrownBy(() -> new RateLimitDefinition(null, 5, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitDefinition("Invalid_Name", 5, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitDefinition("ok-name", 0, Duration.ofSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitDefinition("ok-name", 5, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitDefinition("ok-name", 5, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitDefinition("ok-name", 5, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void keysProduceDeterministicStorageKeyAndShortLogIdentity() {
        RateLimitDefinition def = new RateLimitDefinition("login", 5, Duration.ofMinutes(1));
        String storageKey = RateLimitKeys.storageKey(def, "alice@example.com");
        String logId = RateLimitKeys.logIdentity(def, "alice@example.com");

        assertThat(storageKey).startsWith("login:");
        assertThat(storageKey).hasSize("login:".length() + 64);
        assertThat(logId).hasSize(12);
        assertThat(storageKey).contains(logId);
    }

    @Test
    void failClosedReturnsFullRefillIntervalWhenAtLeastOneSecond() {
        RateLimitDefinition def = RateLimitDefinition.failClosed("slow-limit", 2, Duration.ofSeconds(10));
        RateLimitStore store = mock(RateLimitStore.class);
        when(store.tryConsume(anyString(), anyLong(), any())).thenThrow(new RuntimeException("down"));
        RateLimitTelemetry telemetry = new RateLimitTelemetry(
                new SimpleMeterRegistry(), Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        RateLimiter limiter = new RateLimiter(def, store, telemetry);

        assertThat(limiter.tryAcquire("caller")).contains(Duration.ofSeconds(5));
    }
}
