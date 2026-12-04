package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Splits a served definition's credit estimate into one line per step, from the prices of its step types. */
final class EstimateBreakdown {

    private EstimateBreakdown() {
    }

    /** The distinct step types a run of {@code steps} is priced by, so one price read covers them all. */
    static Set<String> typesOf(List<WorkflowStep> steps) {
        Set<String> types = new LinkedHashSet<>();
        for (WorkflowStep step : steps) {
            types.addAll(IterateStepConfig.effectiveTypes(step.getType(), step.getConfig()));
        }
        return types;
    }

    /**
     * One line per step in the given order, an iterate step priced as the run start guard prices it.
     *
     * @throws IllegalStateException when a type a step runs has no entry in {@code prices}
     */
    static WorkflowEstimateView of(List<WorkflowStep> steps, Map<String, Long> prices) {
        List<WorkflowEstimateView.Line> lines = steps.stream()
                .map(step -> new WorkflowEstimateView.Line(step.getId(), step.getStepOrder(), step.getType(),
                        creditsOf(step, prices)))
                .toList();
        return new WorkflowEstimateView(lines.stream().mapToLong(WorkflowEstimateView.Line::credits).sum(), lines);
    }

    private static long creditsOf(WorkflowStep step, Map<String, Long> prices) {
        long credits = 0;
        for (String type : IterateStepConfig.effectiveTypes(step.getType(), step.getConfig())) {
            Long price = prices.get(type);
            if (price == null) {
                throw new IllegalStateException("no price for step type " + type);
            }
            credits += price;
        }
        return credits;
    }
}
