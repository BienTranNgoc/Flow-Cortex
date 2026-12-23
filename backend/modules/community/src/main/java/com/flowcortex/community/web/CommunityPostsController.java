package com.flowcortex.community.web;

import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.FeedSort;
import com.flowcortex.community.application.PostService;
import com.flowcortex.community.application.PostService.Author;
import com.flowcortex.community.application.PostService.PostView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/community/posts}: the feed, for signed-in members. A post the caller may not see, and an edit or
 * delete of another member's post, are always the same 404.
 */
@RestController
@RequestMapping("/api/v1/community/posts")
class CommunityPostsController {

    static final int MAX_BODY = 4000;
    static final int MAX_IMAGES = 4;

    private final PostService posts;
    private final CommunityCaller caller;

    CommunityPostsController(PostService posts, CommunityCaller caller) {
        this.posts = posts;
        this.caller = caller;
    }

    @Operation(operationId = "listCommunityPosts")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityPostPage list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "newest") @Pattern(regexp = "newest|following|popular|saved") String sort,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = CommunityMembersController.DEFAULT_SIZE) @Min(1)
            @Max(CommunityMembersController.MAX_SIZE) int size) {
        CursorPage<PostView> page = posts.feed(caller.require(jwt), FeedSort.valueOf(sort.toUpperCase(Locale.ROOT)),
                cursor, size);
        return new CommunityPostPage(page.items().stream().map(CommunityPost::from).toList(), page.nextCursor());
    }

    /** {@code imageUploadIds} come from the profile-image upload route. */
    @Operation(operationId = "createCommunityPost")
    @ApiResponse(responseCode = "201")
    @ApiResponse(responseCode = "422",
            description = "COMMUNITY_PROFILE_REQUIRED, COMMUNITY_WORKFLOW_UNAVAILABLE or COMMUNITY_IMAGE_REFUSED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "hourly limit reached (Retry-After)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityPost create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewCommunityPost body) {
        return CommunityPost.from(posts.create(caller.require(jwt), body.body(),
                body.imageUploadIds() == null ? List.of() : body.imageUploadIds(), body.workflowId()));
    }

    @Operation(operationId = "getCommunityPost")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "unknown, or not shown to the caller",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(value = "/{postId}", produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityPost get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        return CommunityPost.from(posts.get(postId, caller.require(jwt)));
    }

    /** Changes the text only. */
    @Operation(operationId = "editCommunityPost")
    @PutMapping(value = "/{postId}", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityPost edit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId,
            @Valid @RequestBody CommunityPostText body) {
        return CommunityPost.from(posts.edit(caller.require(jwt), postId, body.body()));
    }

    @Operation(operationId = "deleteCommunityPost")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{postId}")
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        posts.delete(caller.require(jwt), postId);
    }

    @Operation(operationId = "likeCommunityPost")
    @ApiResponse(responseCode = "204", description = "liked, also when the caller already had")
    @ApiResponse(responseCode = "422", description = "COMMUNITY_PROFILE_REQUIRED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PutMapping("/{postId}/like")
    void like(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        posts.like(caller.require(jwt), postId);
    }

    @Operation(operationId = "unlikeCommunityPost")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{postId}/like")
    void unlike(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        posts.unlike(caller.require(jwt), postId);
    }

    @Operation(operationId = "saveCommunityPost")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PutMapping("/{postId}/save")
    void save(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        posts.save(caller.require(jwt), postId);
    }

    @Operation(operationId = "unsaveCommunityPost")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{postId}/save")
    void unsave(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID postId) {
        posts.unsave(caller.require(jwt), postId);
    }

    record NewCommunityPost(@NotBlank @VisibleText @Size(max = MAX_BODY) String body,
            @Size(max = MAX_IMAGES) List<@NotNull UUID> imageUploadIds, UUID workflowId) {
    }

    record CommunityPostText(@NotBlank @VisibleText @Size(max = MAX_BODY) String body) {
    }

    record CommunityAuthor(
            @Schema(requiredMode = RequiredMode.REQUIRED) String username,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasAvatar) {

        static CommunityAuthor from(Author author) {
            return new CommunityAuthor(author.username(), author.name(), author.hasAvatar());
        }
    }

    /** {@code url} is a signed link that stops working after a while. */
    record CommunityPostImage(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String url,
            @Schema(requiredMode = RequiredMode.REQUIRED) int width,
            @Schema(requiredMode = RequiredMode.REQUIRED) int height) {
    }

    /** Both parts are absent when the attached workflow is no longer available. */
    record CommunityPostWorkflow(UUID id, String name) {
    }

    /** {@code workflow} is absent when none was attached, {@code editedAt} until the first edit. */
    record CommunityPost(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) CommunityAuthor author,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean own,
            @Schema(requiredMode = RequiredMode.REQUIRED) String body,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt,
            Instant editedAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityPostImage> images,
            CommunityPostWorkflow workflow,
            @Schema(requiredMode = RequiredMode.REQUIRED) long likeCount,
            @Schema(requiredMode = RequiredMode.REQUIRED) long replyCount,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean liked,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean saved) {

        static CommunityPost from(PostView view) {
            return new CommunityPost(view.id(), CommunityAuthor.from(view.author()), view.own(), view.body(),
                    view.createdAt(), view.editedAt(),
                    view.images().stream().map(image -> new CommunityPostImage(image.id(), image.url(), image.width(),
                            image.height())).toList(),
                    view.workflow() == null ? null
                            : new CommunityPostWorkflow(view.workflow().id(), view.workflow().name()),
                    view.likes(), view.replies(), view.liked(), view.saved());
        }
    }

    record CommunityPostPage(@Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityPost> items,
            String nextCursor) {
    }
}
