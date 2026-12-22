package com.flowcortex.workflow.web.advideo;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.workflow.application.advideo.AdVideoInputChecks;
import com.flowcortex.workflow.web.CurrentUserResolver;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AdVideoInputChecksController {
    private static final String LIMIT = "ad-video-input-check";
    private final AdVideoInputChecks checks;
    private final CurrentUserResolver users;
    private final RateLimiter limiter;

    AdVideoInputChecksController(AdVideoInputChecks checks, CurrentUserResolver users, RateLimiters limiters) {
        this.checks = checks;
        this.users = users;
        this.limiter = limiters.named(LIMIT);
    }

    @Bean
    static RateLimitDefinition adVideoInputCheckLimit() {
        return RateLimitDefinition.failClosed(LIMIT, 12, Duration.ofMinutes(1));
    }

    @ApiResponse(responseCode = "200", description = "OK", content = @Content(
            mediaType = MediaType.APPLICATION_JSON_VALUE,
            schema = @Schema(implementation = AdVideoInputChecks.Result.class)))
    @ApiResponse(responseCode = "400", description = "Invalid request payload or Idempotency-Key header.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "503", description = "Ad Video, workflow, or media service is disabled.",
            content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(value = "/api/v1/ad-videos/input-checks", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    AdVideoInputChecks.Result checkAdVideoInputs(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody AdVideoRunRequest request) {
        UUID owner = users.require(jwt);
        if (limiter.tryAcquire(owner.toString()).isPresent()) {
            return new AdVideoInputChecks.Result("unavailable", List.of());
        }
        return checks.check(owner, request.draft(), request.uploadIds(), request.mcUploadId(),
                request.backgroundUploadId());
    }
}
