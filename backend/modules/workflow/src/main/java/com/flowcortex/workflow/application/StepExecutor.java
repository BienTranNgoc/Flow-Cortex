package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.RateLine;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Duration;
import java.util.List;

/**
 * Runs one step type. An {@link Mode#INLINE} executor does the work on an application thread
 * and returns the step's output; a {@link Mode#REMOTE} executor only hands the step to the media
 * engine, inside the claim transaction, and returns {@code null} — its result arrives as an event.
 * Either signals a step failure with a code by throwing {@link StepFailedException}.
 */
interface StepExecutor {

    enum Mode {
        INLINE,
        REMOTE,
        /** Starts a child run in the claim and finishes when that run ends. */
        NESTED,
        /** Creates child steps of the same run in the claim and finishes from their rows. */
        FANOUT
    }

    /** Which thread pool an inline step runs on; a step that waits on a provider must not hold a shared thread. */
    enum Pool {
        SHARED,
        PROVIDER
    }

    enum InputPolicy {
        RESOLVED,
        STORED,
        STORED_WITH_OUTPUTS
    }

    String type();

    Mode mode();

    /** Only read for an {@link Mode#INLINE} step. */
    default Pool pool() {
        return Pool.SHARED;
    }

    /** Stored policies are reserved for media assets snapshotted when the run starts. */
    default InputPolicy inputPolicy() {
        return InputPolicy.RESOLVED;
    }

    default InputPolicy inputPolicy(String config) {
        return inputPolicy();
    }

    /** Whether uploaded assets must be snapshotted on this step in addition to its resolved input. */
    default boolean bindsRunInputs() {
        return inputPolicy() != InputPolicy.RESOLVED;
    }

    /** How long one run of this step may take once picked up; bounds its run deadline. */
    Duration maxRuntime();

    /** How long a claimed step may wait for pickup. An inline step is picked up by a local thread, so the lease bounds it. */
    default Duration queueTimeout(Duration lease) {
        return lease;
    }

    /** Whether this step type may run now; a workflow with a step that may not is refused at start. */
    default boolean available() {
        return true;
    }

    /** What a run start answers when {@link #available()} is false; the dubbing refusal unless the type says otherwise. */
    default LocalizedStatusException unavailableRefusal() {
        return new DubDisabledException();
    }

    /**
     * Whether an inline step of this type reads the files of earlier steps through {@code outputInputs}; a
     * remote step always may. A type answering true is exempt from the "only a remote step reads outputInputs"
     * refusal at save.
     */
    default boolean readsOutputInputs() {
        return false;
    }

    /**
     * The lines that price one step of this type with {@code config} when its price is not the type's fixed
     * price; empty means the step is priced by its type.
     */
    default List<RateLine> rateLines(String config) {
        return List.of();
    }

    /**
     * Whether the files this inline step records in {@link StepContext#storedOutputs()} are registered as the
     * step's media assets when its completion is accepted.
     */
    default boolean registersStoredOutputs() {
        return false;
    }

    /**
     * Whether this type runs on the model the catalog resolves for its capability; a run that starts with such a
     * step is refused when no model resolves. False for every executor that picks its own model.
     */
    default boolean routesModel() {
        return false;
    }

    /** Whether this step is charged from recorded rate lines at completion rather than at claim. */
    default boolean chargesOnCompletion() {
        return false;
    }

    String execute(StepContext context);
}
