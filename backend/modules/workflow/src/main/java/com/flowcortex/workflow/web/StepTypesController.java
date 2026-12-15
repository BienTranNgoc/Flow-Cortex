package com.flowcortex.workflow.web;

import com.flowcortex.workflow.application.StepTypesView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/step-types} — what a signed-in member can set on each step type: the params schema, the models and
 * tiers a step may be pinned to, and the price table while credits are on. Authenticated by
 * {@code :shared:security}'s default chain.
 */
@RestController
@RequestMapping("/api/v1/step-types")
class StepTypesController {

    private final StepTypesView stepTypes;
    private final CurrentUserResolver currentUserResolver;

    StepTypesController(StepTypesView stepTypes, CurrentUserResolver currentUserResolver) {
        this.stepTypes = stepTypes;
        this.currentUserResolver = currentUserResolver;
    }

    @Operation(operationId = "getStepTypes")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "401", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<List<StepTypeResponse>> getStepTypes(@AuthenticationPrincipal Jwt jwt) {
        currentUserResolver.require(jwt);
        return ResponseEntity.ok(stepTypes.list().stream().map(StepTypeResponse::from).toList());
    }
}
