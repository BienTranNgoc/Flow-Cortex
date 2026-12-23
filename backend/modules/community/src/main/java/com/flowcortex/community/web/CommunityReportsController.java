package com.flowcortex.community.web;

import com.flowcortex.community.application.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A member reports a post or reply to the platform's staff. A repeated report gets the answer of the first. */
@RestController
@RequestMapping("/api/v1/community/posts/{postId}")
class CommunityReportsController {

    static final int MAX_DETAILS = 1000;

    private final ReportService reports;
    private final CommunityCaller caller;

    CommunityReportsController(ReportService reports, CommunityCaller caller) {
        this.reports = reports;
        this.caller = caller;
    }

    @Operation(operationId = "reportCommunityPost")
    @ApiResponse(responseCode = "204")
    @ApiResponse(responseCode = "403", description = "own post",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "unknown, or not shown to the caller",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "hourly limit reached (Retry-After)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping(value = "/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reportPost(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId,
            @Valid @RequestBody CommunityReportRequest body) {
        reports.reportPost(caller.require(jwt), postId, body.reason(), body.details());
    }

    @Operation(operationId = "reportCommunityReply")
    @ApiResponse(responseCode = "204")
    @ApiResponse(responseCode = "403", description = "own reply",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "unknown, or not shown to the caller",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "hourly limit reached (Retry-After)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping(value = "/replies/{replyId}/report", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reportReply(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId, @PathVariable UUID replyId,
            @Valid @RequestBody CommunityReportRequest body) {
        reports.reportReply(caller.require(jwt), postId, replyId, body.reason(), body.details());
    }

    record CommunityReportRequest(
            @Schema(allowableValues = {"spam", "harmful", "scam", "inappropriate", "other"})
            @NotNull @Pattern(regexp = "spam|harmful|scam|inappropriate|other") String reason,
            @Size(max = MAX_DETAILS) String details) {
    }
}
