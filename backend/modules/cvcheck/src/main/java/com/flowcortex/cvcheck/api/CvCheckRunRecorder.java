package com.flowcortex.cvcheck.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Optional SPI implemented by the workflow module to record direct CV Checker executions in the
 * member's run history ({@code /runs}) and to read their reports back.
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

    /** A run's title, null when it has none, and the CV report its evaluation step produced. */
    record RecordedCheck(String title, String reportJson) {
    }

    /**
     * The CV report of a run, only when the run belongs to {@code ownerId}, is not deleted, completed and has a
     * completed CV evaluation step with an output; empty otherwise.
     */
    Optional<RecordedCheck> findCompletedReport(UUID runId, UUID ownerId);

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
