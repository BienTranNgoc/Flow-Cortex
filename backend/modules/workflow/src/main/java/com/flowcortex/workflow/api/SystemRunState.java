package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Where a system run stands, whatever its end.
 *
 * @param status         {@code running}, {@code waiting_approval}, {@code completed}, {@code error},
 *                       {@code cancelling} or {@code cancelled}
 * @param failureCode    the code of the first failed step, or {@code null}
 * @param failureMessage the run's error message, or {@code null}
 * @param creditsCharged debits minus refunds; 0 while credits are switched off
 * @param finishedAt     {@code null} while the run goes on
 */
public record SystemRunState(UUID runId, String status, String failureCode, String failureMessage,
        long creditsCharged, Instant startedAt, Instant finishedAt, List<Step> steps) {

    /**
     * One step: {@code output} is its stored text and {@code outputs} its stored files, both only once it completed.
     */
    public record Step(int stepOrder, String type, String status, String errorCode, String output,
            List<RunResultView.Output> outputs) {
    }
}
