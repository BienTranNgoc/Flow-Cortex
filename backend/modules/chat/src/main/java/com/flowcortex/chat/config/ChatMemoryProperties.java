package com.flowcortex.chat.config;

import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.chat.memory.*}; every field also defaults here so the record is off with no
 * configuration at all. Kept apart from {@link ChatProperties} so that record's constructor does not change.
 * Read once at startup; readers of the switch go through {@link ChatMemorySwitch}.
 */
@Validated
@ConfigurationProperties("flowcortex.chat.memory")
public record ChatMemoryProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("PT5M") Duration debounce,
        @DefaultValue("PT5M") Duration lease,
        @DefaultValue("PT30S") Duration poll,
        @DefaultValue("2") @Min(1) int workers,
        @DefaultValue("100") @Min(1) int maxFacts,
        @DefaultValue("50") @Min(1) int factsPerTurn) {

    private static final Duration MIN_LEASE = Duration.ofMinutes(2);

    public ChatMemoryProperties {
        if (lease.compareTo(MIN_LEASE) < 0) {
            throw new IllegalArgumentException(
                    "flowcortex.chat.memory.lease (" + lease + ") must be at least " + MIN_LEASE);
        }
        if (workers < 1) {
            throw new IllegalArgumentException("flowcortex.chat.memory.workers (" + workers + ") must be at least 1");
        }
        if (maxFacts < 1) {
            throw new IllegalArgumentException(
                    "flowcortex.chat.memory.max-facts (" + maxFacts + ") must be at least 1");
        }
        if (factsPerTurn > maxFacts) {
            throw new IllegalArgumentException("flowcortex.chat.memory.facts-per-turn (" + factsPerTurn
                    + ") must not exceed max-facts (" + maxFacts + ")");
        }
    }
}
