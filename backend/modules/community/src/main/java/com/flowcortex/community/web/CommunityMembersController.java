package com.flowcortex.community.web;

import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.MemberProfileService;
import com.flowcortex.community.application.MemberProfileService.MemberLine;
import com.flowcortex.community.application.MemberProfileService.ProfileView;
import com.flowcortex.community.application.PageCursor;
import com.flowcortex.community.application.RelationService;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.web.OwnCommunityController.BlockView;
import com.flowcortex.profile.api.ProfileAvatars.Avatar;
import com.flowcortex.workflow.api.PublishedWorkflows.PublishedWorkflow;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/community/members/{username}}: another member's page and the caller's relation to them. The reads
 * take an optional token (see {@link CommunitySecurityConfig}); a member the caller may not see is always the same
 * 404. No answer carries an id, email or phone of a member.
 */
@RestController
@RequestMapping("/api/v1/community/members/{username}")
class CommunityMembersController {

    static final int MAX_SIZE = 50;
    static final String DEFAULT_SIZE = "20";

    private final MemberProfileService profiles;
    private final RelationService relations;
    private final CommunityCaller caller;

    CommunityMembersController(MemberProfileService profiles, RelationService relations, CommunityCaller caller) {
        this.profiles = profiles;
        this.relations = relations;
        this.caller = caller;
    }

    @Operation(operationId = "getCommunityMember")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "404", description = "unknown, or not shown to the caller",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    MemberProfileResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            HttpServletRequest request) {
        return MemberProfileResponse.from(profiles.view(username, caller.viewer(jwt, request)));
    }

    /** The bytes themselves, checked like the page on every read: a signed link would name the member's id. */
    @Operation(operationId = "getCommunityMemberAvatar")
    @ApiResponse(responseCode = "200", content = @Content(mediaType = "image/*",
            schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/avatar")
    ResponseEntity<InputStreamResource> avatar(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            HttpServletRequest request) {
        Avatar avatar = profiles.avatar(username, caller.viewer(jwt, request));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(avatar.contentType()))
                .contentLength(avatar.bytes()).body(new InputStreamResource(avatar.content()));
    }

    @Operation(operationId = "listCommunityMemberWorkflows")
    @GetMapping(value = "/workflows", produces = MediaType.APPLICATION_JSON_VALUE)
    MemberWorkflowPage workflows(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size, HttpServletRequest request) {
        UUID viewer = caller.viewer(jwt, request);
        CursorPage<PublishedWorkflow> page = profiles.workflows(username, viewer, PageCursor.decode(cursor), size);
        return new MemberWorkflowPage(page.items().stream()
                .map(row -> new MemberWorkflow(row.id(), row.name(), row.publishedAt())).toList(), page.nextCursor());
    }

    @Operation(operationId = "listCommunityFollowers")
    @GetMapping(value = "/followers", produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityMemberPage followers(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size, HttpServletRequest request) {
        return members(Side.FOLLOWERS, jwt, username, cursor, size, request);
    }

    @Operation(operationId = "listCommunityFollowing")
    @GetMapping(value = "/following", produces = MediaType.APPLICATION_JSON_VALUE)
    CommunityMemberPage following(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = DEFAULT_SIZE) @Min(1) @Max(MAX_SIZE) int size, HttpServletRequest request) {
        return members(Side.FOLLOWING, jwt, username, cursor, size, request);
    }

    @Operation(operationId = "followCommunityMember")
    @ApiResponse(responseCode = "204", description = "following, also when the caller already was")
    @ApiResponse(responseCode = "422", description = "COMMUNITY_SELF or COMMUNITY_PROFILE_REQUIRED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = "hourly limit reached (Retry-After)",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PutMapping("/follow")
    void follow(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        relations.follow(caller.require(jwt), username);
    }

    @Operation(operationId = "unfollowCommunityMember")
    @ApiResponse(responseCode = "204", description = "not following, whoever the name belongs to")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/follow")
    void unfollow(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        relations.unfollow(caller.require(jwt), username);
    }

    @Operation(operationId = "blockCommunityMember")
    @PostMapping(value = "/block", produces = MediaType.APPLICATION_JSON_VALUE)
    BlockView block(@AuthenticationPrincipal Jwt jwt, @PathVariable String username) {
        return BlockView.from(relations.block(caller.require(jwt), username));
    }

    private CommunityMemberPage members(Side side, Jwt jwt, String username, String cursor, int size,
            HttpServletRequest request) {
        UUID viewer = caller.viewer(jwt, request);
        CursorPage<MemberLine> page = profiles.members(side, username, viewer, PageCursor.decode(cursor), size);
        return new CommunityMemberPage(page.items().stream().map(CommunityMember::from).toList(), page.nextCursor());
    }

    /**
     * {@code joinedMonth} is {@code yyyy-MM}; the three counts are absent when the member does not show numbers.
     */
    record MemberProfileResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) String username,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String bio,
            @Schema(requiredMode = RequiredMode.REQUIRED, example = "2026-12") String joinedMonth,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasAvatar,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean self,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean following,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean followsYou,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean listsOpen,
            Long followerCount, Long followingCount, Long workflowCount) {

        static MemberProfileResponse from(ProfileView view) {
            boolean counted = view.stats() != null;
            return new MemberProfileResponse(view.username(), view.name(), view.bio(), view.joined().toString(),
                    view.hasAvatar(), view.self(), view.following(), view.followsYou(), view.listsOpen(),
                    counted ? view.stats().followers() : null, counted ? view.stats().following() : null,
                    counted ? view.stats().workflows() : null);
        }
    }

    record MemberWorkflow(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant publishedAt) {
    }

    record MemberWorkflowPage(@Schema(requiredMode = RequiredMode.REQUIRED) List<MemberWorkflow> items,
            String nextCursor) {
    }

    /** {@code open} is false for a follower on the caller's own list whose page the caller may not see. */
    record CommunityMember(
            @Schema(requiredMode = RequiredMode.REQUIRED) String username,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean hasAvatar,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean open,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean self,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean following) {

        static CommunityMember from(MemberLine line) {
            return new CommunityMember(line.username(), line.name(), line.hasAvatar(), line.open(), line.self(),
                    line.following());
        }
    }

    record CommunityMemberPage(@Schema(requiredMode = RequiredMode.REQUIRED) List<CommunityMember> items,
            String nextCursor) {
    }
}
