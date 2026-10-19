package com.flowcortex.workflow.web;

import static com.flowcortex.workflow.web.RunListBounds.MAX_PAGE;
import static com.flowcortex.workflow.web.RunListBounds.MAX_PAGE_SIZE;
import static com.flowcortex.workflow.web.RunListBounds.RUN_STATUS_PATTERN;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.application.RunCancellation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/runs} — the caller's own runs, newest first, and {@code /api/v1/runs/{id}} — read
 * a run's status + steps. ALWAYS owner-scoped (even for a run of a shared workflow definition, and
 * for an ADMIN) — unknown or foreign run id is a 404, not an empty 200. An out-of-range
 * {@code page}/{@code size} or an unknown {@code status} is a 400 naming the parameter.
 */
@RestController
@RequestMapping("/api/v1/runs")
class RunsController {

    private final WorkflowRunService workflowRunService;
    private final RunCancellation runCancellation;
    private final CurrentUserResolver currentUserResolver;
    private final CreditAccounts creditAccounts;

    RunsController(WorkflowRunService workflowRunService, RunCancellation runCancellation,
            CurrentUserResolver currentUserResolver, CreditAccounts creditAccounts) {
        this.workflowRunService = workflowRunService;
        this.runCancellation = runCancellation;
        this.currentUserResolver = currentUserResolver;
        this.creditAccounts = creditAccounts;
    }

    @Operation(operationId = "listMyRuns")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PageView<MemberRunResponse>> listMyRuns(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
            @Parameter(schema = @Schema(allowableValues = {"running", "waiting_approval", "completed", "error",
                    "cancelling", "cancelled"}))
            @RequestParam(required = false) @Pattern(regexp = RUN_STATUS_PATTERN) String status) {
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(
                workflowRunService.listOwnRuns(currentUserId, page, size, status).map(MemberRunResponse::from));
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> getRun(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(RunResponse.from(workflowRunService.getRun(currentUserId, id), creditAccounts));
    }

    /**
     * Stops the caller's run: 200 with the run ({@code cancelling} while a step is still in flight,
     * else {@code cancelled}; a repeat changes nothing), 409 once it finished, 404 if not theirs.
     */
    @PostMapping(value = "/{id}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> cancelRun(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(RunResponse.from(runCancellation.cancelRun(currentUserId, id), creditAccounts));
    }

    @GetMapping(value = "/{id}/steps/{order}/outputs/{name}/url", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<OutputUrlResponse> getOutputUrl(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
            @PathVariable int order, @PathVariable String name) {
        UUID currentUserId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(OutputUrlResponse.from(workflowRunService.getOutputUrl(currentUserId, id, order, name)));
    }
}
