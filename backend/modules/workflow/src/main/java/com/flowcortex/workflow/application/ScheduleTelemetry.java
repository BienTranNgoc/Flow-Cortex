package com.flowcortex.workflow.application;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * What the schedule tick reports. Tags are fixed words only (a pause reason, a refusal class, a pass result),
 * never an id, an input or an exception message.
 */
@Component
class ScheduleTelemetry {

    static final String FIRE = "workflow.schedule.fire";
    static final String PASSES = "workflow.schedule.tick.passes";
    static final String DURATION = "workflow.schedule.tick.duration";
    static final String LAG = "workflow.schedule.fire.lag.seconds";
    static final String OVERDUE = "workflow.schedule.overdue";

    private final MeterRegistry meters;
    private final AtomicLong overdue = new AtomicLong();
    private final DistributionSummary lag;
    private final Timer duration;

    ScheduleTelemetry(MeterRegistry meters) {
        this.meters = meters;
        this.lag = DistributionSummary.builder(LAG).baseUnit("seconds").publishPercentiles(0.5, 0.95, 0.99)
                .register(meters);
        this.duration = Timer.builder(DURATION).register(meters);
        Gauge.builder(OVERDUE, overdue, AtomicLong::get).register(meters);
        // Registered up front so every series exists at 0 before the first pass.
        for (String result : new String[] {"ok", "error", "disabled"}) {
            meters.counter(PASSES, "result", result);
        }
        meters.counter(FIRE, "outcome", "started", "reason", "none");
    }

    /** One schedule handled: {@code outcome} is started, refused, paused, skipped, lost or error. */
    void fired(String outcome, String reason) {
        meters.counter(FIRE, "outcome", outcome, "reason", reason).increment();
    }

    /** How late a claimed fire is: now minus the overdue cursor. */
    void lag(Instant cursor, Instant now) {
        lag.record(Math.max(0, Duration.between(cursor, now).toSeconds()));
    }

    void overdue(long count) {
        overdue.set(count);
    }

    /** @param result {@code ok}, {@code error} or {@code disabled} */
    void pass(String result, Duration elapsed) {
        meters.counter(PASSES, "result", result).increment();
        duration.record(elapsed);
    }
}
