package com.flowcortex.workflow.application;

import com.flowcortex.jobs.api.ClusterJob;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Starts the runs of due schedules. One instance holds the job at a time through the cluster runner; the wait is
 * measured from the end of a pass, so a pass never overlaps itself. The lease is shorter than the default: a
 * pass has a four-minute budget, and a dead holder should free the job sooner. While schedules are switched off a
 * run reads and writes nothing.
 */
@Component
class ScheduleTickJob implements ClusterJob {

    private final ScheduleTick tick;
    private final ScheduleTelemetry telemetry;
    private final boolean enabled;
    private final Duration interval;

    ScheduleTickJob(ScheduleTick tick, ScheduleTelemetry telemetry,
            @Value("${flowcortex.workflow.schedules.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.schedules.tick-interval:PT1M}") Duration interval) {
        this.tick = tick;
        this.telemetry = telemetry;
        this.enabled = enabled;
        this.interval = interval;
    }

    @Override
    public String name() {
        return "workflow.schedule-tick";
    }

    @Override
    public Duration interval() {
        return interval;
    }

    @Override
    public Duration lease() {
        return Duration.ofMinutes(5);
    }

    @Override
    public void run() {
        if (!enabled) {
            telemetry.pass("disabled", Duration.ZERO);
            return;
        }
        tick.pass();
    }
}
