package com.flowcortex.llm.cooldown;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the shared model cooldown. A model that fails {@code failureThreshold} times within
 * {@code failureWindow} of the window's first failure is skipped for {@code duration}. Every store
 * operation is bounded to {@code storeTimeout}; 250 ms is also the least a Hikari connection wait can be.
 *
 * @param enabled          with false no store is read or written
 * @param failureThreshold failures that trip a cooldown, at least 1
 * @param failureWindow    how long after its first failure a window still counts
 * @param duration         how long a tripped model is skipped
 * @param storeTimeout     the bound on one read, write or list, at least 250 ms
 */
@ConfigurationProperties("flowcortex.llm.cooldown")
public record CooldownProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("3") int failureThreshold,
        @DefaultValue("5s") Duration failureWindow,
        @DefaultValue("60s") Duration duration,
        @DefaultValue("250ms") Duration storeTimeout) {

    static final Duration MIN_STORE_TIMEOUT = Duration.ofMillis(250);

    private static final String PREFIX = "flowcortex.llm.cooldown.";

    public CooldownProperties {
        if (failureThreshold < 1) {
            throw new IllegalArgumentException(PREFIX + "failure-threshold must be at least 1");
        }
        if (failureWindow == null || !failureWindow.isPositive()) {
            throw new IllegalArgumentException(PREFIX + "failure-window must be positive");
        }
        if (duration == null || !duration.isPositive()) {
            throw new IllegalArgumentException(PREFIX + "duration must be positive");
        }
        if (storeTimeout == null || storeTimeout.compareTo(MIN_STORE_TIMEOUT) < 0) {
            throw new IllegalArgumentException(PREFIX + "store-timeout must be at least 250ms");
        }
    }
}
