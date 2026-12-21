package com.flowcortex.chat.turn;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class ChatTelemetryTest {

    @Test
    void recordsTurnAndRefusedCounters() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        ChatTelemetry telemetry = new ChatTelemetry(meters);

        telemetry.turn("done", "ok", 100, 50, System.nanoTime() - 10_000_000L);
        telemetry.turn("failed", "timeout", 0, 0, System.nanoTime());
        telemetry.refused("chat-quota");

        assertThat(meters.counter(ChatTelemetry.TURN_COUNTER, "outcome", "done").count()).isEqualTo(1.0);
        assertThat(meters.counter(ChatTelemetry.TURN_COUNTER, "outcome", "failed").count()).isEqualTo(1.0);
        assertThat(meters.counter(ChatTelemetry.REFUSED_COUNTER, "reason", "chat-quota").count()).isEqualTo(1.0);
    }
}
