package com.flowcortex.asset.application;

import com.flowcortex.jobs.api.PublicationRetryPolicy;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * A purged asset's file that cannot be handed back to expiry is tried again for a week, because giving up leaves
 * its bytes for ever: 174 attempts, waiting 1, 2, 4, 8, 16, 32 and then 60 minutes after the previous one began.
 */
@Component
class AssetFileReleaseRetryPolicy implements PublicationRetryPolicy {

    private static final int MAX_ATTEMPTS = 174;
    private static final int LONGEST_WAIT_MINUTES = 60;

    @Override
    public Class<?> eventType() {
        return AssetFileReleaseRequested.class;
    }

    @Override
    public int maxAttempts() {
        return MAX_ATTEMPTS;
    }

    @Override
    public Duration delayAfter(int attempts) {
        int doublings = Math.min(Math.max(attempts, 1) - 1, 6);
        return Duration.ofMinutes(Math.min(1L << doublings, LONGEST_WAIT_MINUTES));
    }

    @Override
    public boolean critical() {
        return true;
    }

    @Override
    public String describe(Object event) {
        return "assetId=" + ((AssetFileReleaseRequested) event).assetId();
    }
}
