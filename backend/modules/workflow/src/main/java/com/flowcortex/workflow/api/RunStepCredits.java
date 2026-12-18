package com.flowcortex.workflow.api;

import java.util.Map;
import java.util.UUID;

/**
 * What each top-level step of a run has been charged and what it was estimated to cost, for the run read.
 */
public interface RunStepCredits {

    /**
     * One step's numbers. {@code charged} is debits minus refunds over all its attempts, an iterate step's item
     * charges included; {@code estimated} is the step priced from the config the run stored for it, {@code null}
     * when it cannot be priced.
     */
    record StepCredits(Long charged, Long estimated) {
    }

    /**
     * The numbers of every top-level step of the run, by step id; empty while credits are switched off, so a
     * caller reads a missing entry as {@code null} for both.
     */
    Map<UUID, StepCredits> forRun(RunView run);
}
