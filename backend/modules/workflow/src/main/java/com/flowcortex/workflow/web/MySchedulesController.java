package com.flowcortex.workflow.web;

import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.schedule.ScheduleService;
import com.flowcortex.workflow.web.ScheduleResponses.ScheduleListItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/schedules} — the caller's own schedules across workflows, each with its workflow's name. The
 * per-workflow routes live in {@link SchedulesController}, which is mapped under a workflow id. The service answers
 * 503 {@code feature.turnedOff} while the schedules switch is off; a malformed {@code status}, {@code page} or
 * {@code size} is still a 400. Authenticated by {@code :shared:security}'s default chain.
 */
@RestController
@RequestMapping("/api/v1/schedules")
class MySchedulesController {

    private static final int MAX_PAGE_SIZE = 100;
    /** Keeps {@code page * size} within an {@code int}, the offset type Spring Data pages with. */
    private static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE;

    private final ScheduleService schedules;
    private final CurrentUserResolver currentUserResolver;

    MySchedulesController(ScheduleService schedules, CurrentUserResolver currentUserResolver) {
        this.schedules = schedules;
        this.currentUserResolver = currentUserResolver;
    }

    @ApiResponse(responseCode = "400", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(operationId = "listSchedules",
            summary = "The caller's schedules whose workflow is visible: active by next fire, then paused")
    @ResponseStatus(HttpStatus.OK)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PageView<ScheduleListItem>> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) @Schema(allowableValues = {"active", "paused"}) String status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return ResponseEntity.ok(schedules.list(currentUserResolver.require(jwt), status, page, size)
                .map(ScheduleListItem::from));
    }
}
