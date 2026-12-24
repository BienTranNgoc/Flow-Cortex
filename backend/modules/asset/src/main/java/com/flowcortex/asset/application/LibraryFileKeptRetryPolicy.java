package com.flowcortex.asset.application;

import com.flowcortex.jobs.api.PublicationRetryPolicy;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * A file that cannot be confirmed (the store is down) is tried again for about the day a pending file lives:
 * 54 attempts, waiting 1, 2, 4, 8, 16 and then 30 minutes after the previous one began.
 */
@Component
class LibraryFileKeptRetryPolicy implements PublicationRetryPolicy {

    private static final int MAX_ATTEMPTS = 54;
    private static final int LONGEST_WAIT_MINUTES = 30;

    @Override
    public Class<?> eventType() {
        return LibraryFileKept.class;
    }

    @Override
    public int maxAttempts() {
        return MAX_ATTEMPTS;
    }

    @Override
    public Duration delayAfter(int attempts) {
        int doublings = Math.min(Math.max(attempts, 1) - 1, 5);
        return Duration.ofMinutes(Math.min(1L << doublings, LONGEST_WAIT_MINUTES));
    }

    /** Giving up leaves a row whose file expires. */
    @Override
    public boolean critical() {
        return true;
    }

    @Override
    public String describe(Object event) {
        return "assetId=" + ((LibraryFileKept) event).assetId();
    }
}
