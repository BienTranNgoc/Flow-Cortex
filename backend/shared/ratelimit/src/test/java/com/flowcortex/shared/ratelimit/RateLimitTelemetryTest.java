package com.flowcortex.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RateLimitTelemetryTest {

    private static final RateLimitDefinition DEF = new RateLimitDefinition("login", 5, Duration.ofMinutes(1));

    @Test
    void rejectedIncrementsCounter() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        RateLimitTelemetry telemetry = new RateLimitTelemetry(meters, clock);

        telemetry.rejected(DEF, "user@example.com", Duration.ofMillis(200));
        telemetry.rejected(DEF, "user@example.com", Duration.ofSeconds(12));

        Counter counter = meters.find("rate_limit.rejections").tag("limiter", "login").counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(2.0);
    }

    @Test
    void storeFailedThrottlesLogsAndResetsAfterInterval() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        RateLimitTelemetry telemetry = new RateLimitTelemetry(meters, clock);
        RuntimeException cause = new RuntimeException("db down");

        telemetry.storeFailed(DEF, cause);
        clock.advance(Duration.ofSeconds(20));
        telemetry.storeFailed(DEF, cause);
        clock.advance(Duration.ofSeconds(45));
        telemetry.storeFailed(DEF, cause);

        Counter counter = meters.find("rate_limit.store.failures").tag("limiter", "login").counter();
        assertThat(counter).isNotNull();
        assertThat(counter.count()).isEqualTo(3.0);
    }

    @Test
    void neverThrowsWhenMeterRegistryOrClockFails() {
        MeterRegistry brokenMeters = mock(MeterRegistry.class);
        when(brokenMeters.counter(anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("meter failure"));
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        RateLimitTelemetry brokenTelemetry = new RateLimitTelemetry(brokenMeters, fixed);

        assertThatCode(() -> brokenTelemetry.rejected(DEF, "id", Duration.ofSeconds(1))).doesNotThrowAnyException();
        assertThatCode(() -> brokenTelemetry.storeFailed(DEF, new RuntimeException("cause")))
                .doesNotThrowAnyException();

        Clock brokenClock = mock(Clock.class);
        when(brokenClock.instant()).thenThrow(new IllegalStateException("clock failure"));
        RateLimitTelemetry doubleBroken = new RateLimitTelemetry(brokenMeters, brokenClock);

        assertThatCode(() -> doubleBroken.rejected(DEF, "id", Duration.ofSeconds(1))).doesNotThrowAnyException();
        assertThatCode(() -> doubleBroken.storeFailed(DEF, new RuntimeException("cause")))
                .doesNotThrowAnyException();
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now;

        private MutableClock(Instant initial) {
            this.now = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            now.updateAndGet(t -> t.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
