package com.flowcortex.workflow.web;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.WorkflowReadiness;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Whether the live draft could start a run; {@code message} is in the caller's language. */
record WorkflowReadinessResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean ready,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Fault> faults,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<String> unavailableTypes) {

    /** {@code stepOrder} is 0 and {@code stepId} null for a fault of the whole workflow. */
    record Fault(
            @Schema(requiredMode = RequiredMode.REQUIRED) int stepOrder,
            @Schema(nullable = true) UUID stepId,
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"INCOMPLETE", "UNAVAILABLE"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED) String message) {
    }

    static WorkflowReadinessResponse from(WorkflowReadiness readiness,
            Function<LocalizedMessage, String> text) {
        return new WorkflowReadinessResponse(readiness.ready(),
                readiness.faults().stream()
                        .map(fault -> new Fault(fault.stepOrder(), fault.stepId(), fault.kind().name(),
                                text.apply(fault.message())))
                        .toList(),
                readiness.unavailableTypes());
    }
}
