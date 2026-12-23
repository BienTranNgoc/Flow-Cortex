package com.flowcortex.llm.gateway;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What one provider attempt leaves behind: the {@code llm.requests} timer (tags {@code model} and
 * {@code outcome} only), an {@code llm.attempt} observation and one log line. None of them carries the
 * prompt, the answer, a provider message or the key.
 */
public final class SlotTelemetry {

    private static final Logger LOG = LoggerFactory.getLogger(SlotTelemetry.class);

    static final String OBSERVATION = "llm.attempt";

    private final MeterRegistry meters;

    private final ObservationRegistry observations;

    public SlotTelemetry(MeterRegistry meters, ObservationRegistry observations) {
        this.meters = meters;
        this.observations = observations;
    }

    /** Opens the attempt's observation; the caller makes the request inside its scope. */
    public Observation start(String slot, String model, int attempt) {
        return Observation.createNotStarted(OBSERVATION, observations)
                .lowCardinalityKeyValue("slot", slot)
                .lowCardinalityKeyValue("model", model)
                .highCardinalityKeyValue("attempt", String.valueOf(attempt))
                .start();
    }

    /** Closes the observation, records the timer and writes the log line. {@code detail} is appended as is. */
    public void finish(Observation observation, String slot, String model, int attempt, String outcome, int status,
            long startedNanos, String detail) {
        long latencyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
        observation.lowCardinalityKeyValue("outcome", outcome).stop();
        record(slot, model, attempt, outcome, status, latencyMillis, detail);
    }

    /** One model the resolver left out of a slot's chain for this call. */
    public void skipped(String slot, String model) {
        Counter.builder("llm.slot.skipped")
                .description("Models left out of a slot's chain because the registry marks them inactive")
                .tag("slot", slot)
                .tag("model", model)
                .register(meters)
                .increment();
    }

    /** A call whose chain the registry could not narrow; carries no prompt, answer or key. */
    public void degraded(String slot, String reason) {
        LOG.warn("llm.slot.degraded slot={} reason={}", slot, reason);
    }

    /** A chat round that moves to the next model of its chain; {@code reason} is the failure kind in lower case. */
    public void chatFallback(String slot, String model, String reason) {
        LOG.warn("llm.chat.fallback slot={} model={} reason={}", slot, model, reason);
        Counter.builder("llm.chat.fallback")
                .description("Chat rounds that moved past a model before it had answered anything")
                .tag("slot", slot)
                .tag("model", model)
                .register(meters)
                .increment();
    }

    /** One model the call passed over because it is cooling after repeated faults. */
    public void cooldownSkipped(String slot, String model) {
        Counter.builder("llm.cooldown.skipped")
                .description("Models passed over in a slot's chain because they are cooling")
                .tag("slot", slot)
                .tag("model", model)
                .register(meters)
                .increment();
    }

    /** An answer that was not strict JSON and a local repair made usable; {@code tier} names the repair. */
    public void repaired(String slot, String model, String tier) {
        Counter.builder("llm.json.repaired")
                .description("Answers a local repair turned into JSON, by repair tier")
                .tag("slot", slot)
                .tag("model", model)
                .tag("tier", tier)
                .register(meters)
                .increment();
    }

    /** A call that ended because the time its caller gave it ran out before another request could start. */
    public void deadlineReached(String slot, String model) {
        LOG.warn("llm.slot.deadline slot={} model={}", slot, model);
    }

    /** For a call that never reached the provider, such as a missing key. */
    public void record(String slot, String model, int attempt, String outcome, int status, long latencyMillis,
            String detail) {
        Timer.builder("llm.requests")
                .description("Calls to the language model provider, by model and outcome")
                .tag("model", model)
                .tag("outcome", outcome)
                .register(meters)
                .record(latencyMillis, TimeUnit.MILLISECONDS);
        String line = "llm.request outcome={} status={} model={} slot={} attempt={} latency_ms={}{}";
        Object[] values = {outcome, status == 0 ? "none" : status, model, slot, attempt, latencyMillis, detail};
        switch (outcome) {
            case "answered", "blocked" -> LOG.info(line, values);
            case "config_error" -> LOG.error(line, values);
            default -> LOG.warn(line, values);
        }
    }
}
