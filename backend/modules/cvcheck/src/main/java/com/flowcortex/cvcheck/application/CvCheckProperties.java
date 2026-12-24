package com.flowcortex.cvcheck.application;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Bound from {@code flowcortex.cvcheck.*}; every value has its default in {@code application.yml}. Read once at
 * startup, so a change needs a restart.
 *
 * @param enabled         off answers both CV check endpoints with 503 before any model, feed or charge is touched
 * @param memberPerMinute calls to either endpoint per member per minute
 * @param checkPerDay     CV evaluations per member per day
 * @param jobsPerDay      job recommendations per member per day
 * @param translatePerDay report translations per member per day
 * @param shortReport     asks for fewer and shorter report items, so a slow self-hosted model finishes in time
 */
@Validated
@ConfigurationProperties("flowcortex.cvcheck")
public record CvCheckProperties(
        boolean enabled,
        @Min(1) int memberPerMinute,
        @Min(1) int checkPerDay,
        @Min(1) int jobsPerDay,
        @Min(1) int translatePerDay,
        boolean shortReport) {
}
