package com.flowcortex.cvcheck.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Optional SPI implemented by the workflow module to record direct CV Checker executions in the
 * member's run history ({@code /runs}).
 */
public interface CvCheckRunRecorder {

    /**
     * Records a completed CV evaluation run. {@code runId} matches the credit ledger id so credits
     * charged for the evaluation appear on the run row.
     */
    void recordCompleted(
            UUID runId,
            UUID ownerId,
            String title,
            String inputSummary,
            String reportJson,
            Instant startedAt,
            Instant finishedAt);

    /** Records a failed CV evaluation run. */
    void recordFailed(
            UUID runId,
            UUID ownerId,
            String title,
            String inputSummary,
            String errorCode,
            String errorMessage,
            Instant startedAt,
            Instant finishedAt);
}
