package com.flowcortex.llm.cooldown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.gateway.ModelVendor;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class CooldownGateTest {

    private final PostgresCooldownStore store = mock(PostgresCooldownStore.class);

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private Logger gateLogger;

    @BeforeEach
    void captureLogs() {
        gateLogger = (Logger) LoggerFactory.getLogger(CooldownGate.class);
        logs.start();
        gateLogger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        gateLogger.detachAppender(logs);
    }

    private static CooldownProperties properties(boolean enabled) {
        return new CooldownProperties(enabled, 3, Duration.ofSeconds(5), Duration.ofSeconds(60),
                Duration.ofMillis(250));
    }

    @Test
    void aDisabledGateRunsNoStatement() {
        CooldownGate gate = new CooldownGate(properties(false), store);

        assertThat(gate.coolingAmong(List.of("gemini-a", "gemini-b"))).isEmpty();
        gate.recordFailure("gemini-a", ModelVendor.GEMINI, "timeout");
        assertThat(gate.active()).isEmpty();

        verifyNoInteractions(store);
    }

    @Test
    void aDisabledGateNeedsNoStore() {
        CooldownGate gate = new CooldownGate(properties(false), null);

        assertThat(gate.enabled()).isFalse();
        assertThat(gate.coolingAmong(List.of("gemini-a"))).isEmpty();
    }

    @Test
    void anEnabledGateForwardsToTheStore() {
        when(store.coolingAmong(List.of("gemini-a"))).thenReturn(java.util.Set.of("gemini-a"));
        when(store.recordFailure(any(), any(), any())).thenReturn(PostgresCooldownStore.Trip.NONE);
        CooldownGate gate = new CooldownGate(properties(true), store);

        assertThat(gate.coolingAmong(List.of("gemini-a"))).containsExactly("gemini-a");
        gate.recordFailure("gemini-a", ModelVendor.GEMINI, "upstream");

        verify(store).recordFailure("gemini-a", ModelVendor.GEMINI, "upstream");
        assertThat(logs.list).as("no trip, no log line").isEmpty();
    }

    @Test
    void aTripWritesOneWarnWithVendorModelEndAndReasonOnly() {
        Instant until = Instant.parse("2026-11-27T10:01:00Z");
        when(store.recordFailure("seed-2-0-mini-260428", ModelVendor.ARK, "timeout"))
                .thenReturn(new PostgresCooldownStore.Trip(true, until));
        CooldownGate gate = new CooldownGate(properties(true), store);

        gate.recordFailure("seed-2-0-mini-260428", ModelVendor.ARK, "timeout");

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).isEqualTo(
                    "llm.cooldown.started vendor=ark model=seed-2-0-mini-260428 until=2026-11-27T10:01:00Z reason=timeout");
        });
    }
}
