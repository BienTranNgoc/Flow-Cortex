package com.flowcortex.workflow.api;

import java.util.UUID;

/** Reads the per-step credit estimate of a workflow the caller can read. */
public interface WorkflowEstimates {

    /**
     * The estimate over the steps {@code callerId} is served, each priced with its stored configuration.
     * Throws a 404 when the workflow is unknown, deleted or not visible to the caller.
     */
    WorkflowEstimateView estimateOf(UUID callerId, UUID workflowId);
}
