package com.flowcortex.community.web;

import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.MemberProfileService;
import com.flowcortex.community.application.MemberProfileService.OwnSettings;
import com.flowcortex.community.application.PageCursor;
import com.flowcortex.community.application.RelationService;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v1/community/me}: the caller's own page settings and the members they blocked. */
@RestController
@RequestMapping("/api/v1/community/me")
class OwnCommunityController {

    static final int MAX_BIO = 300;

    private final MemberProfileService profiles;
    private final RelationService relations;
    private final CommunityCaller caller;

    OwnCommunityController(MemberProfileService profiles, RelationService relations, CommunityCaller caller) {
        this.profiles = profiles;
        this.relations = relations;
        this.caller = caller;
    }

    @Operation(operationId = "getOwnCommunityProfile")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    OwnCommunityProfile get(@AuthenticationPrincipal Jwt jwt) {
        return OwnCommunityProfile.from(profiles.ownSettings(caller.require(jwt)));
    }

    @Operation(operationId = "saveOwnCommunityProfile")
    @ApiResponse(responseCode = "200")
    @ApiResponse(responseCode = "422", description = "COMMUNITY_USERNAME_REQUIRED",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    OwnCommunityProfile save(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SaveCommunityProfile body) {
        return OwnCommunityProfile.from(profiles.saveSettings(caller.require(jwt), body.enabled(),
                body.openToVisitors(), body.bio()));
    }

    @Operation(operationId = "listCommunityBlocks")
    @GetMapping(value = "/blocks", produces = MediaType.APPLICATION_JSON_VALUE)
    BlockPage blocks(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = CommunityMembersController.DEFAULT_SIZE) @Min(1)
            @Max(CommunityMembersController.MAX_SIZE) int size) {
        CursorPage<Block> page = relations.blocks(caller.require(jwt), PageCursor.decode(cursor), size);
        return new BlockPage(page.items().stream().map(BlockView::from).toList(), page.nextCursor());
    }

    @Operation(operationId = "unblockCommunityMember")
    @ApiResponse(responseCode = "204")
    @ApiResponse(responseCode = "404", description = "unknown block, or not the caller's",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/blocks/{blockId}")
    void unblock(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID blockId) {
        relations.unblock(caller.require(jwt), blockId);
    }

    /** {@code username} is absent until the member chose one; without it the page cannot be switched on. */
    record OwnCommunityProfile(
            String username,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean enabled,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean openToVisitors,
            @Schema(requiredMode = RequiredMode.REQUIRED) String bio) {

        static OwnCommunityProfile from(OwnSettings settings) {
            return new OwnCommunityProfile(settings.username(), settings.enabled(), settings.openToVisitors(),
                    settings.bio());
        }
    }

    record SaveCommunityProfile(@NotNull Boolean enabled, @NotNull Boolean openToVisitors,
            @NotNull @Size(max = MAX_BIO) String bio) {
    }

    /** {@code id} names the block, not the member; the names are those at the time of the block. */
    @Schema(name = "CommunityBlock")
    record BlockView(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String username,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) Instant blockedAt) {

        static BlockView from(Block block) {
            return new BlockView(block.id(), block.username(), block.name(), block.createdAt());
        }
    }

    @Schema(name = "CommunityBlockPage")
    record BlockPage(@Schema(requiredMode = RequiredMode.REQUIRED) List<BlockView> items, String nextCursor) {
    }
}
