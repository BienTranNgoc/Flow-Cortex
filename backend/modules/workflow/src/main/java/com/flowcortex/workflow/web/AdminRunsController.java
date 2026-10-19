package com.flowcortex.workflow.web;

import static com.flowcortex.workflow.web.RunListBounds.MAX_PAGE;
import static com.flowcortex.workflow.web.RunListBounds.MAX_PAGE_SIZE;
import static com.flowcortex.workflow.web.RunListBounds.RUN_STATUS_PATTERN;

import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.WorkflowRunService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/admin} — every user's runs and every remote step, newest first, for an ADMIN.
 * Not owner-scoped, which is why it sits behind the admin chain as well as this role check. An
 * out-of-range {@code page}/{@code size} or an unknown {@code status} is a 400 naming the parameter.
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasRole('ADMIN')")
class AdminRunsController {

    private final WorkflowRunService workflowRunService;
    private final CurrentUserResolver currentUserResolver;

    AdminRunsController(WorkflowRunService workflowRunService, CurrentUserResolver currentUserResolver) {
        this.workflowRunService = workflowRunService;
        this.currentUserResolver = currentUserResolver;
    }

    @Operation(operationId = "listAdminRuns")
    @GetMapping(value = "/runs", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PageView<AdminRunResponse>> listRuns(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
            @Parameter(schema = @Schema(allowableValues = {"running", "waiting_approval", "completed", "error",
                    "cancelling", "cancelled"}))
            @RequestParam(required = false)
            @Pattern(regexp = RUN_STATUS_PATTERN) String status) {
        currentUserResolver.requireAdmin(jwt);
        return ResponseEntity.ok(workflowRunService.listAllRuns(page, size, status).map(AdminRunResponse::from));
    }

    @Operation(operationId = "listAdminMediaJobs")
    @GetMapping(value = "/media/jobs", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PageView<MediaJobResponse>> listMediaJobs(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
            @Parameter(schema = @Schema(allowableValues = {"pending", "running", "completed", "error"}))
            @RequestParam(required = false) @Pattern(regexp = "pending|running|completed|error") String status) {
        currentUserResolver.requireAdmin(jwt);
        return ResponseEntity.ok(workflowRunService.listRemoteSteps(page, size, status).map(MediaJobResponse::from));
    }
}
