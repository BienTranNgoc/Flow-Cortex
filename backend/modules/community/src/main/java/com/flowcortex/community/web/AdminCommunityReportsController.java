package com.flowcortex.community.web;

import com.flowcortex.community.application.ReportQueueService;
import com.flowcortex.community.application.ReportQueueService.ReasonCount;
import com.flowcortex.community.application.ReportQueueService.ReportedView;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.community.web.CommunityPostsController.CommunityPostImage;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequirePermission;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.audit.AdminAudit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/admin/community-reports}: reported posts and replies, one row each, and what staff do about them. It
 * answers while the community switch is off too. {@code id} is the id of the post or reply, which is what the audit
 * log keeps, never the text or a note.
 */
@RestController
@RequestMapping("/api/v1/admin/community-reports")
class AdminCommunityReportsController {

    private static final int MAX_PAGE_SIZE = 100;
    /** Keeps {@code page * size} within an {@code int}. */
    private static final int MAX_PAGE = Integer.MAX_VALUE / MAX_PAGE_SIZE;
    private static final String KINDS = "post|reply";

    private final ReportQueueService queue;
    private final CommunityCaller caller;

    AdminCommunityReportsController(ReportQueueService queue, CommunityCaller caller) {
        this.queue = queue;
        this.caller = caller;
    }

    @Operation(operationId = "listCommunityReports")
    @RequirePermission(Permission.MODERATION_REPORT_VIEW)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    PageView<CommunityReportRow> list(
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size,
            @RequestParam(defaultValue = "open") @Pattern(regexp = "open|handled") String status) {
        return queue.list("open".equals(status), page, size).map(CommunityReportRow::from);
    }

    @Operation(operationId = "hideCommunityContent")
    @AdminAudit(value = "community_report.hide", params = "kind")
    @RequirePermission({Permission.MODERATION_REPORT_RESOLVE, Permission.MODERATION_CONTENT_HIDE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{kind}/{id}/hide")
    void hide(@AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp = KINDS) String kind,
            @PathVariable UUID id) {
        queue.hide(caller.require(jwt), kindOf(kind), id);
    }

    @Operation(operationId = "restoreCommunityContent")
    @AdminAudit(value = "community_report.restore", params = "kind")
    @RequirePermission({Permission.MODERATION_REPORT_RESOLVE, Permission.MODERATION_CONTENT_HIDE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{kind}/{id}/restore")
    void restore(@PathVariable @Pattern(regexp = KINDS) String kind, @PathVariable UUID id) {
        queue.restore(kindOf(kind), id);
    }

    @Operation(operationId = "dismissCommunityReports")
    @AdminAudit(value = "community_report.dismiss", params = "kind")
    @RequirePermission(Permission.MODERATION_REPORT_RESOLVE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/{kind}/{id}/dismiss")
    void dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp = KINDS) String kind,
            @PathVariable UUID id) {
        queue.dismiss(caller.require(jwt), kindOf(kind), id);
    }

    private static Kind kindOf(String name) {
        return Kind.valueOf(name.toUpperCase(Locale.ROOT));
    }

    record CommunityReportReason(
            @Schema(requiredMode = RequiredMode.REQUIRED) String reason,
            @Schema(requiredMode = RequiredMode.REQUIRED) long count) {

        static CommunityReportReason from(ReasonCount given) {
            return new CommunityReportReason(given.reason(), given.count());
        }
    }

    /** No reporter is named. {@code reasons} and {@code notes} come from the open reports, or from all once handled. */
    record CommunityReportRow(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"post", "reply"}) String kind,
            @Schema(requiredMode = RequiredMode.REQUIRED) String authorName,
            @Schema(requiredMode = RequiredMode.REQUIRED) String authorUsername,
            @Schema(requiredMode = RequiredMode.REQUIRED) String body,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityPostImage> images,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean hidden,
            @Schema(requiredMode = RequiredMode.REQUIRED) long openReports,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityReportReason> reasons,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> notes,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant lastReportedAt) {

        static CommunityReportRow from(ReportedView view) {
            return new CommunityReportRow(view.content().id(), view.content().kind().name().toLowerCase(Locale.ROOT),
                    view.content().name(), view.content().username(), view.content().body(),
                    view.images().stream().map(image -> new CommunityPostImage(image.id(), image.url(), image.width(),
                            image.height())).toList(),
                    view.content().hidden(), view.content().openReports(),
                    view.reasons().stream().map(CommunityReportReason::from).toList(), view.notes(),
                    view.content().lastReportedAt());
        }
    }
}
