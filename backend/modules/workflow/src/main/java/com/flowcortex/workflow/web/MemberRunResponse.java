package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.MemberRunView;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/**
 * One row of the caller's run history. {@code status} is the lowercase wire value; {@code input}
 * is the run's display input (the uploaded file's name for a media run).
 */
record MemberRunResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID workflowId,
        @Schema(requiredMode = RequiredMode.REQUIRED) String workflowName,
        String input,
        @Schema(requiredMode = RequiredMode.REQUIRED) String status,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant startedAt,
        Instant finishedAt) {

    static MemberRunResponse from(MemberRunView view) {
        return new MemberRunResponse(view.id(), view.workflowId(), view.workflowName(), view.input(), view.status(),
                view.startedAt(), view.finishedAt());
    }
}
