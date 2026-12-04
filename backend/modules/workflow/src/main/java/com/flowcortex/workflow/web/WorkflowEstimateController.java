package com.flowcortex.workflow.web;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.api.WorkflowEstimates;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/workflows/{id}/estimate} — the credits of each step of a workflow the caller can read. */
@RestController
@RequestMapping("/api/v1/workflows")
class WorkflowEstimateController {

    private final WorkflowEstimates workflowEstimates;
    private final CurrentUserResolver currentUserResolver;
    private final CreditAccounts creditAccounts;

    WorkflowEstimateController(WorkflowEstimates workflowEstimates, CurrentUserResolver currentUserResolver,
            CreditAccounts creditAccounts) {
        this.workflowEstimates = workflowEstimates;
        this.currentUserResolver = currentUserResolver;
        this.creditAccounts = creditAccounts;
    }

    @Operation(operationId = "getWorkflowEstimate")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = WorkflowEstimateResponse.class)))
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/{id}/estimate", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<WorkflowEstimateResponse> getWorkflowEstimate(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id) {
        if (!creditAccounts.enabled()) {
            throw new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("feature.turnedOff"));
        }
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(WorkflowEstimateResponse.from(workflowEstimates.estimateOf(currentUserId, id)));
    }
}
