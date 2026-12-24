package com.flowcortex.settings.web;

import com.flowcortex.settings.api.SettingActors;
import com.flowcortex.settings.application.AuthLookService;
import com.flowcortex.settings.application.AuthLookService.HistoryEntry;
import com.flowcortex.settings.application.AuthLookService.Schedule;
import com.flowcortex.settings.application.AuthLookService.Values;
import com.flowcortex.settings.infrastructure.AuthLookStore.Period;
import com.flowcortex.settings.web.AuthLookPeriodResponse.State;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.security.Principal;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/admin/auth-look}: the seasonal look schedule. Every write answers with the schedule after it. */
@RestController
@RequestMapping("/api/v1/admin/auth-look")
class AdminAuthLookController {

    private static final int MAX_PAGE = 100_000;
    private static final int MAX_PAGE_SIZE = 100;

    private final AuthLookService looks;
    private final SettingActors actors;

    AdminAuthLookController(AuthLookService looks, SettingActors actors) {
        this.looks = looks;
        this.actors = actors;
    }

    /** {@code periods} holds every live and coming period, then the last ended ones. */
    @Schema(name = "AdminAuthLook")
    record AdminAuthLook(
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant serverTime,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) AuthLookPeriodResponse live,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) AuthLookPeriodResponse next,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<AuthLookPeriodResponse> periods,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String loginUrl) {
    }

    /** A null {@code startsAt} turns the look on now; a missing {@code endsAt} is answered 422, not 400. */
    @Schema(name = "AuthLookPeriodCreate")
    record AuthLookPeriodCreate(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"christmas", "tet"})
            @NotNull @Pattern(regexp = "christmas|tet") String look,
            @Schema(types = {"string", "null"}, format = "date-time") Instant startsAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant endsAt,
            Boolean replaceLive) {
    }

    @Schema(name = "AuthLookPeriodUpdate")
    record AuthLookPeriodUpdate(
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant endsAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull Integer version) {
    }

    @Schema(name = "AuthLookPeriodEnd")
    record AuthLookPeriodEnd(@Schema(requiredMode = RequiredMode.REQUIRED) @NotNull Integer version) {
    }

    @Schema(name = "AuthLookHistoryEntry")
    record AuthLookHistoryEntry(
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) Values previousValue,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"object", "null"}) Values newValue,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String changedBy,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant changedAt) {
    }

    @Operation(operationId = "getAdminAuthLook")
    @RequirePermission(Permission.PLATFORM_SETTING_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    AdminAuthLook get() {
        Schedule schedule = looks.schedule();
        Map<UUID, String> emails = emailsOf(schedule.periods().stream().map(Period::updatedBy));
        List<AuthLookPeriodResponse> periods = schedule.periods().stream()
                .map(period -> AuthLookPeriodResponse.of(period, schedule.now(), emails))
                .toList();
        return new AdminAuthLook(schedule.now(), first(periods, State.LIVE), first(periods, State.UPCOMING), periods,
                looks.loginUrl());
    }

    @Operation(operationId = "createAuthLookPeriod")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "409", description = "auth_look_overlap",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "auth_look_end_past and other time refusals",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "auth_look.create", resourceParam = "",
            capture = {"look", "startsAt", "endsAt", "replaceLive"})
    @RequirePermission(Permission.PLATFORM_SETTING_UPDATE)
    @PostMapping(value = "/periods", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    AdminAuthLook create(Principal caller, @Valid @RequestBody AuthLookPeriodCreate body) {
        looks.create(body.look(), body.startsAt(), body.endsAt(), Boolean.TRUE.equals(body.replaceLive()),
                actor(caller));
        return get();
    }

    @Operation(operationId = "updateAuthLookPeriod")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "not-found (unknown id)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "auth_look_stale or _not_editable or _overlap",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "auth_look_end_past and other time refusals",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "auth_look.update", capture = {"endsAt"})
    @RequirePermission(Permission.PLATFORM_SETTING_UPDATE)
    @PutMapping(value = "/periods/{id}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    AdminAuthLook update(Principal caller, @PathVariable UUID id, @Valid @RequestBody AuthLookPeriodUpdate body) {
        looks.updateEnd(id, body.endsAt(), body.version(), actor(caller));
        return get();
    }

    @Operation(operationId = "endAuthLookPeriod")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "not-found (unknown id)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "auth_look_stale or auth_look_not_editable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "auth_look.end")
    @RequirePermission(Permission.PLATFORM_SETTING_UPDATE)
    @PostMapping(value = "/periods/{id}/end", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    AdminAuthLook end(Principal caller, @PathVariable UUID id, @Valid @RequestBody AuthLookPeriodEnd body) {
        looks.end(id, body.version(), actor(caller));
        return get();
    }

    @Operation(operationId = "deleteAuthLookPeriod")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "not-found (unknown id)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "auth_look_stale or auth_look_not_editable",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @AdminAudit(value = "auth_look.delete")
    @RequirePermission(Permission.PLATFORM_SETTING_UPDATE)
    @DeleteMapping(value = "/periods/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    AdminAuthLook delete(Principal caller, @PathVariable UUID id, @RequestParam int version) {
        looks.delete(id, version, actor(caller));
        return get();
    }

    @Operation(operationId = "listAuthLookHistory")
    @RequirePermission(Permission.PLATFORM_SETTING_VIEW)
    @GetMapping(value = "/history", produces = MediaType.APPLICATION_JSON_VALUE)
    PageView<AuthLookHistoryEntry> history(
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        PageView<HistoryEntry> entries = looks.history(page, size);
        Map<UUID, String> emails = emailsOf(entries.items().stream().map(HistoryEntry::changedBy));
        return entries.map(entry -> new AuthLookHistoryEntry(entry.previousValue(), entry.newValue(),
                entry.changedBy() == null ? null : emails.get(entry.changedBy()), entry.changedAt()));
    }

    private Map<UUID, String> emailsOf(Stream<UUID> ids) {
        Set<UUID> distinct = new LinkedHashSet<>(ids.filter(Objects::nonNull).toList());
        return distinct.isEmpty() ? Map.of() : actors.emailsOf(distinct);
    }

    private static AuthLookPeriodResponse first(List<AuthLookPeriodResponse> periods, State state) {
        return periods.stream().filter(period -> period.state() == state).findFirst().orElse(null);
    }

    private static UUID actor(Principal caller) {
        return UUID.fromString(caller.getName());
    }
}
