package com.flowcortex.workflow.api;

import java.time.Instant;

/**
 * Where the clip provider says a running step waits, as last reported: {@code phase} is {@code in_queue},
 * {@code starting_machine}, {@code no_capacity} or {@code rendering}; {@code queuePosition} counts the jobs ahead;
 * the estimate is a range of seconds until done. Each of the three numbers is {@code null} when not reported.
 */
public record RunStepVendorWaitView(String phase, Integer queuePosition, Integer etaMinSeconds,
        Integer etaMaxSeconds, Instant reportedAt) {
}
