package com.flowcortex.workflow.api;

import java.util.List;
import java.util.UUID;

/**
 * The credit estimate of a workflow as one caller is served it: the sum and the credits of each step, in step order.
 * An {@code iterate} step's credits include its child steps.
 */
public record WorkflowEstimateView(long totalCredits, List<Line> steps) {

    /** One served step and what a run of it is charged. */
    public record Line(UUID stepId, int stepOrder, String type, long credits) {
    }
}
