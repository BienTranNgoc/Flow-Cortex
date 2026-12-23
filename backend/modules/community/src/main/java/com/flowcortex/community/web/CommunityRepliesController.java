package com.flowcortex.community.web;

import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.PageCursor;
import com.flowcortex.community.application.ReplyService;
import com.flowcortex.community.application.ReplyService.ReplyView;
import com.flowcortex.community.web.CommunityPostsController.CommunityAuthor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/community/posts/{postId}/replies}: oldest first; a reply cannot be replied to. */
@RestController
@RequestMapping("/api/v1/community/posts/{postId}/replies")
class CommunityRepliesController {

    static final int MAX_BODY = 1000;

    private final ReplyService replies;
    private final CommunityCaller caller;

    CommunityRepliesController(ReplyService replies, CommunityCaller caller) {
        this.replies = replies;
        this.caller = caller;
    }

    @Operation(operationId = "listCommunityReplies")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityReplyPage list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = CommunityMembersController.DEFAULT_SIZE) @Min(1)
            @Max(CommunityMembersController.MAX_SIZE) int size) {
        CursorPage<ReplyView> page = replies.list(postId, caller.require(jwt), PageCursor.decode(cursor), size);
        return new CommunityReplyPage(page.items().stream().map(CommunityReply::from).toList(), page.nextCursor());
    }

    @Operation(operationId = "createCommunityReply")
    @ApiResponse(responseCode = "201")
    @ApiResponse(responseCode = "422", description = "COMMUNITY_PROFILE_REQUIRED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "hourly limit reached (Retry-After)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    CreatedCommunityReply create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId,
            @Valid @RequestBody CommunityReplyText body) {
        return new CreatedCommunityReply(replies.add(caller.require(jwt), postId, body.body()));
    }

    @Operation(operationId = "deleteCommunityReply")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{replyId}")
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId, @PathVariable UUID replyId) {
        replies.delete(caller.require(jwt), postId, replyId);
    }

    record CommunityReplyText(@NotBlank @VisibleText @Size(max = MAX_BODY) String body) {
    }

    record CreatedCommunityReply(@Schema(requiredMode = RequiredMode.REQUIRED) UUID id) {
    }

    record CommunityReply(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) CommunityAuthor author,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean own,
            @Schema(requiredMode = RequiredMode.REQUIRED) String body,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

        static CommunityReply from(ReplyView view) {
            return new CommunityReply(view.id(), CommunityAuthor.from(view.author()), view.own(), view.body(),
                    view.createdAt());
        }
    }

    record CommunityReplyPage(@Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityReply> items,
            String nextCursor) {
    }
}
