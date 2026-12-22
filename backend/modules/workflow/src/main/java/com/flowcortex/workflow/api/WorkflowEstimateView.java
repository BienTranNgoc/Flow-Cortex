package com.flowcortex.workflow.api;

import java.util.List;
import java.util.UUID;

/**
 * The credit estimate of a workflow as one caller is served it: the sum and the credits of each step, in step order.
 * An {@code iterate} step's credits include its child steps. A step that cannot be priced carries {@code null}
 * credits and makes {@code complete} false; {@code totalCredits} is then the sum of the priced steps, a lower bound.
 */
public record WorkflowEstimateView(long totalCredits, boolean complete, List<Line> steps) {

    /** An estimate whose completeness is read off its lines: complete when no line is unpriced. */
    public WorkflowEstimateView(long totalCredits, List<Line> steps) {
        this(totalCredits, steps.stream().allMatch(line -> line.credits() != null), steps);
    }

    /** One served step and what a run of it is charged; {@code credits} is {@code null} when it cannot be priced. */
    public record Line(UUID stepId, int stepOrder, String type, Long credits) {

        public Line(UUID stepId, int stepOrder, String type, long credits) {
            this(stepId, stepOrder, type, Long.valueOf(credits));
        }
    }
}
