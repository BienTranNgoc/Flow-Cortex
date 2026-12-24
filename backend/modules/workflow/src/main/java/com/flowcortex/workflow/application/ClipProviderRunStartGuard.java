package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.ClipAvailability;
import com.flowcortex.workflow.api.ClipAvailabilityReader;
import com.flowcortex.workflow.api.ClipDailyLimitException;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunStartGuard;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Keeps clip steps off a restricted provider's blocked regions and caps each member's clip runs per day. Last in the
 * chain, so a start refused for readiness or credit never takes a daily place. Inert unless the provider is h3 and the
 * steps include a clip step.
 */
@Component
@Order(3)
class ClipProviderRunStartGuard implements RunStartGuard, ClipAvailabilityReader {

    private static final Logger LOG = LoggerFactory.getLogger(ClipProviderRunStartGuard.class);
    private static final ZoneId DAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final ClipGuardProperties properties;
    private final GeoCountryLookup geo;
    private final ClipRunClaims claims;
    private final Clock clock;
    private final ClipCallTargets callTargets;

    ClipProviderRunStartGuard(ClipGuardProperties properties, GeoCountryLookup geo, ClipRunClaims claims, Clock clock,
            ClipCallTargets callTargets) {
        this.properties = properties;
        this.geo = geo;
        this.claims = claims;
        this.clock = clock;
        this.callTargets = callTargets;
    }

    private boolean hasClip(UUID ownerId, List<StepDef> steps) {
        return ClipSteps.any(steps, id -> callTargets.stepsOf(ownerId, id));
    }

    @Override
    public void check(UUID ownerId, UUID workflowId, List<StepDef> steps, StartContext context) {
        if (!properties.active() || !hasClip(ownerId, steps)) {
            return;
        }
        requireAllowedRegion();
        // A film's clips are held by region only; no member can start the film workflow.
        if (!properties.limitOn() || FilmWorkflow.ID.equals(workflowId)) {
            return;
        }
        Instant now = clock.instant();
        boolean room = ClipClaimMode.current() == ClipClaimMode.CLAIM
                ? claims.claimIfBelow(ownerId, properties.dailyRuns(), dayStart(now), now)
                : claims.count(ownerId, dayStart(now), now) < properties.dailyRuns();
        if (!room) {
            throw new ClipDailyLimitException(properties.dailyRuns(), reopensAt(now));
        }
    }

    /** The region block alone, for a schedule being saved or enabled. */
    void checkRegion(UUID ownerId, List<StepDef> steps) {
        if (properties.active() && hasClip(ownerId, steps)) {
            requireAllowedRegion();
        }
    }

    /** The region block alone, for a press that leads to clips which start later without a request. */
    void requireRegionForClips() {
        if (properties.active()) {
            requireAllowedRegion();
        }
    }

    @Override
    public ClipAvailability forOwner(UUID ownerId) {
        return verdictFor(ownerId).withColdStartNotice(properties.active());
    }

    private ClipAvailability verdictFor(UUID ownerId) {
        if (!properties.active()) {
            return ClipAvailability.open();
        }
        if (regionBlocked()) {
            return ClipAvailability.regionBlocked();
        }
        Instant now = clock.instant();
        if (ownerId != null && properties.limitOn() && claims.count(ownerId, dayStart(now), now) >= properties.dailyRuns()) {
            return ClipAvailability.dailyLimit(properties.dailyRuns(), reopensAt(now));
        }
        return ClipAvailability.open();
    }

    private void requireAllowedRegion() {
        if (regionBlocked()) {
            throw new ClipRegionBlockedException();
        }
    }

    private boolean regionBlocked() {
        String ip = clientIp();
        if (ip == null) {
            LOG.debug("Clip region check skipped: no current request");
            return false;
        }
        return geo.countryOf(ip).map(properties.blocked()::contains).orElse(false);
    }

    private static String clientIp() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest().getRemoteAddr() : null;
    }

    private static Instant dayStart(Instant now) {
        return today(now).atStartOfDay(DAY_ZONE).toInstant();
    }

    private static Instant reopensAt(Instant now) {
        return today(now).plusDays(1).atStartOfDay(DAY_ZONE).toInstant();
    }

    private static LocalDate today(Instant now) {
        return now.atZone(DAY_ZONE).toLocalDate();
    }
}
