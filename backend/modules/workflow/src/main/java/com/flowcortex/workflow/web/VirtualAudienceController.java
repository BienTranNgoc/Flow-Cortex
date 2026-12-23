package com.flowcortex.workflow.web;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.workflow.application.VirtualAudience;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Simulated viewers of the caller's own dub review; an unknown or foreign task is a 404. */
@RestController
@RequestMapping("/api/v1/review-tasks/{taskId}/audience-simulations")
class VirtualAudienceController {

    private static final String LIMIT = "audience-simulation";

    private final VirtualAudience audience;
    private final CurrentUserResolver currentUserResolver;
    private final RateLimiter limiter;

    VirtualAudienceController(VirtualAudience audience, CurrentUserResolver currentUserResolver,
            RateLimiters limiters) {
        this.audience = audience;
        this.currentUserResolver = currentUserResolver;
        this.limiter = limiters.named(LIMIT);
    }

    /** Asking costs no credits but spends the AI quota every dub shares, so one member gets a fair part of it. */
    @Bean
    static RateLimitDefinition audienceSimulationLimit() {
        return new RateLimitDefinition(LIMIT, 12, Duration.ofMinutes(10));
    }

    record AudienceLineRequest(@NotNull Integer index, @NotNull String vi) {
    }

    record SimulateAudienceRequest(@NotNull @Valid List<AudienceLineRequest> lines) {
    }

    record ViewerResponse(
            @Schema(requiredMode = RequiredMode.REQUIRED) VirtualAudience.Viewer viewer,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"integer", "null"}, format = "int32")
            Integer leavesAt,
            @Schema(requiredMode = RequiredMode.REQUIRED, types = {"string", "null"}) String reason) {
    }

    record AudienceResponse(@Schema(requiredMode = RequiredMode.REQUIRED) List<ViewerResponse> viewers) {
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AudienceResponse> simulateAudience(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID taskId,
            @Valid @RequestBody SimulateAudienceRequest request) {
        UUID owner = currentUserResolver.require(jwt);
        limiter.tryAcquire(owner.toString()).ifPresent(wait -> {
            throw new AudienceRateLimitedException(wait);
        });
        // A null entry passes validation; it stays null and is refused as a line the task doesn't have.
        List<VirtualAudience.Line> lines = request.lines().stream()
                .map(line -> line == null ? null : new VirtualAudience.Line(line.index(), line.vi())).toList();
        return ResponseEntity.ok(new AudienceResponse(
                audience.simulate(owner, taskId, lines).stream()
                        .map(reaction -> new ViewerResponse(reaction.viewer(), reaction.leavesAt(), reaction.reason()))
                        .toList()));
    }
}
