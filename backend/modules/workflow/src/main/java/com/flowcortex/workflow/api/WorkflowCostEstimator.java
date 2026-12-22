package com.flowcortex.workflow.api;

import java.util.List;

/**
 * What one run of a workflow's steps costs, priced by the pricing the run start credit check uses, so the number
 * on a workflow read equals the total of the estimate endpoint and the amount a run start requires.
 */
public interface WorkflowCostEstimator {

    /**
     * The sum of the priced steps, each priced by its pins and an iterate step as its {@code maxItems} children; a
     * step that cannot be priced adds nothing, so the sum is then a lower bound. {@code null} while credits are
     * switched off.
     */
    Long estimatedCredits(List<WorkflowStepView> steps);
}
