package com.flowcortex.workflow.api;

import java.util.UUID;

/** Reads whether the live draft of a workflow the caller owns could start a run. */
public interface WorkflowReadinessReader {

    /**
     * The readiness of the live steps, never of a saved version. Throws a 404 when the workflow is not visible to the
     * caller and a 403 when it is visible but not the caller's.
     */
    WorkflowReadiness readinessOf(UUID callerId, UUID workflowId);
}
