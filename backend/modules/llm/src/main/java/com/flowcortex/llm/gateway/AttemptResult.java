package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult.Kind;

/**
 * What one request to a model came to. {@code failure} is {@code null} when the attempt ended with an
 * answer or a safety block; {@code result} is {@code null} when the request itself failed. {@code outcome}
 * and {@code detail} are what the timer, the observation and the log line carry; {@code interrupted} says
 * the calling thread was interrupted during the request.
 */
public record AttemptResult<T>(T result, Kind failure, int status, String outcome, String detail,
        boolean interrupted) {

    /** An answered or blocked attempt, or one whose answer was read but unusable ({@code failure} set). */
    public static <T> AttemptResult<T> read(T result, Kind failure, int status, String outcome, String detail) {
        return new AttemptResult<>(result, failure, status, outcome, detail, false);
    }

    /** A request that failed before an answer could be read. */
    public static <T> AttemptResult<T> failed(Kind failure, int status, String outcome, String detail,
            boolean interrupted) {
        return new AttemptResult<>(null, failure, status, outcome, detail, interrupted);
    }
}
