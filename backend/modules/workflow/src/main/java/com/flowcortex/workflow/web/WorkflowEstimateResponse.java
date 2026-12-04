package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.WorkflowEstimateView;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;

/** The credits of a workflow's steps as the caller is served them; no step config. */
@Schema(name = "WorkflowEstimate")
record WorkflowEstimateResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) long totalCredits,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Step> steps) {

    @Schema(name = "WorkflowEstimateStep")
    record Step(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID stepId,
            @Schema(requiredMode = RequiredMode.REQUIRED) int stepOrder,
            @Schema(requiredMode = RequiredMode.REQUIRED) String type,
            @Schema(requiredMode = RequiredMode.REQUIRED) long credits) {
    }

    static WorkflowEstimateResponse from(WorkflowEstimateView view) {
        return new WorkflowEstimateResponse(view.totalCredits(), view.steps().stream()
                .map(line -> new Step(line.stepId(), line.stepOrder(), line.type(), line.credits())).toList());
    }
}
