package com.flowcortex.community.web;

import com.flowcortex.community.application.CommunityConfig;
import com.flowcortex.community.application.CommunityRateLimitedException;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.UserDirectory;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Who is asking. {@link UserDirectory#findById} refuses a suspended account with 403, and a token can outlive its row
 * (404).
 */
@Component
class CommunityCaller {

    private final UserDirectory userDirectory;
    private final RateLimiter visitorReads;

    CommunityCaller(UserDirectory userDirectory, RateLimiters rateLimiters) {
        this.userDirectory = userDirectory;
        this.visitorReads = rateLimiters.named(CommunityConfig.VISITOR_READ);
    }

    UUID require(Jwt jwt) {
        UUID id = UUID.fromString(jwt.getSubject());
        return userDirectory.findById(id)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("user.current.notFound", id)))
                .id();
    }

    /** The signed-in member, or null for a visitor, who spends the budget of their address first. */
    UUID viewer(Jwt jwt, HttpServletRequest request) {
        if (jwt != null) {
            return require(jwt);
        }
        Optional<Duration> wait = visitorReads.tryAcquire(request.getRemoteAddr());
        if (wait.isPresent()) {
            throw new CommunityRateLimitedException(new LocalizedMessage("community.visitor.rateLimited"), wait.get());
        }
        return null;
    }
}
