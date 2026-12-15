package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ScheduleTickJobTest {

    private final ScheduleTick tick = mock(ScheduleTick.class);
    private final ScheduleTelemetry telemetry = mock(ScheduleTelemetry.class);

    private ScheduleTickJob job(boolean enabled) {
        return new ScheduleTickJob(tick, telemetry, enabled, Duration.ofSeconds(30));
    }

    @Test
    void nameMatchesTheClusterNamePattern() {
        assertThat(job(true).name()).isEqualTo("workflow.schedule-tick").matches("[a-z0-9.-]{3,64}");
    }

    @Test
    void intervalComesFromTheProperty() {
        assertThat(job(true).interval()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void leaseIsFiveMinutes() {
        assertThat(job(true).lease()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void offDoesNotCallThePass() {
        job(false).run();

        verify(tick, never()).pass();
        verify(telemetry).pass("disabled", Duration.ZERO);
    }

    @Test
    void onCallsThePassOnce() {
        job(true).run();

        verify(tick, times(1)).pass();
    }
}
