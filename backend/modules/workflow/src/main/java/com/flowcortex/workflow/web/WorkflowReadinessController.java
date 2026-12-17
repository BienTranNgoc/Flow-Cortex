package com.flowcortex.workflow.web;

import com.flowcortex.workflow.api.WorkflowReadinessReader;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.MessageSource;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/workflows/{id}/readiness} — whether the owner's live draft could start a run. */
@RestController
@RequestMapping("/api/v1/workflows")
class WorkflowReadinessController {

    private final WorkflowReadinessReader readinessReader;
    private final CurrentUserResolver currentUserResolver;
    private final MessageSource messages;

    WorkflowReadinessController(WorkflowReadinessReader readinessReader, CurrentUserResolver currentUserResolver,
            MessageSource messages) {
        this.readinessReader = readinessReader;
        this.currentUserResolver = currentUserResolver;
        this.messages = messages;
    }

    @Operation(operationId = "getWorkflowReadiness")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = WorkflowReadinessResponse.class)))
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/{id}/readiness", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<WorkflowReadinessResponse> getWorkflowReadiness(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id, Locale locale) {
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(WorkflowReadinessResponse.from(readinessReader.readinessOf(currentUserId, id),
                message -> messages.getMessage(message, locale)));
    }
}
