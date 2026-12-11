package com.flowcortex.workflow.api;

import com.flowcortex.shared.web.LocalizedMessage;
import java.util.List;
import java.util.UUID;

/**
 * Whether the live draft of a workflow could start a run. {@code ready} is true exactly when {@code faults} is
 * empty; {@code unavailableTypes} lists every step type this server cannot run now, whether the draft uses it or not.
 */
public record WorkflowReadiness(boolean ready, List<Fault> faults, List<String> unavailableTypes) {

    /** What blocks a run: a step the run start would refuse, or a type that cannot run now. */
    public enum Kind {
        INCOMPLETE, UNAVAILABLE
    }

    /** {@code stepOrder} is 0 and {@code stepId} null when the fault belongs to the whole workflow. */
    public record Fault(int stepOrder, UUID stepId, Kind kind, LocalizedMessage message) {
    }
}
