package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ScheduleTelemetryTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ScheduleTelemetry telemetry = new ScheduleTelemetry(registry);

    private double count(String outcome, String reason) {
        return registry.get("workflow.schedule.fire").tag("outcome", outcome).tag("reason", reason).counter().count();
    }

    @Test
    void startedCountsOutcomeStartedReasonNone() {
        telemetry.fired("started", "none");

        assertThat(count("started", "none")).isEqualTo(1.0);
    }

    @Test
    void refusedCountsTheReasonClass() {
        telemetry.fired("refused", "insufficient_credits");

        assertThat(count("refused", "insufficient_credits")).isEqualTo(1.0);
    }

    @Test
    void pausedCountsThePauseReason() {
        telemetry.fired("paused", "textInputOnly");

        assertThat(count("paused", "textInputOnly")).isEqualTo(1.0);
    }

    @Test
    void lagIsNowMinusTheOverdueCursor() {
        Instant now = Instant.parse("2026-12-06T10:02:00Z");

        telemetry.lag(now.minusSeconds(120), now);

        assertThat(registry.get("workflow.schedule.fire.lag.seconds").summary().max()).isEqualTo(120.0);
    }

    @Test
    void overdueGaugeReadsTheLastValue() {
        telemetry.overdue(7);
        telemetry.overdue(3);

        assertThat(registry.get("workflow.schedule.overdue").gauge().value()).isEqualTo(3.0);
    }

    @Test
    void passCountsResultOkErrorDisabled() {
        telemetry.pass("ok", Duration.ofMillis(5));
        telemetry.pass("error", Duration.ofMillis(5));
        telemetry.pass("disabled", Duration.ZERO);

        for (String result : new String[] {"ok", "error", "disabled"}) {
            assertThat(registry.get("workflow.schedule.tick.passes").tag("result", result).counter().count())
                    .isEqualTo(1.0);
        }
        assertThat(registry.get("workflow.schedule.tick.duration").timer().count()).isEqualTo(3L);
    }

    @Test
    void noTagValueIsAnIdOrAMessage() {
        telemetry.fired("started", "none");
        telemetry.fired("paused", "workflowUnavailable");
        telemetry.fired("skipped", "inactive_owner");
        telemetry.pass("ok", Duration.ZERO);
        Pattern word = Pattern.compile("[A-Za-z_]{1,32}");

        for (Meter meter : registry.getMeters()) {
            for (Tag tag : meter.getId().getTags()) {
                if (!"phi".equals(tag.getKey())) { // the percentile gauges of the lag summary carry the quantile
                    assertThat(tag.getValue()).matches(word);
                }
            }
        }
    }
}
