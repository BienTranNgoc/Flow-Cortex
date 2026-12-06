package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult.Kind;

/**
 * What one request to a model came to. {@code failure} is {@code null} when the attempt ended with an
 * answer or a safety block; {@code result} is {@code null} when the request itself failed. {@code outcome}
 * and {@code detail} are what the timer, the observation and the log line carry; {@code interrupted} says
 * the calling thread was interrupted during the request. {@code unparsed} is set on a JSON call whose
 * answer was text that did not parse: the gateway repairs it or, on a slot that asks again, re-asks.
 */
public record AttemptResult<T>(T result, Kind failure, int status, String outcome, String detail,
        boolean interrupted, Unparsed unparsed) {

    /**
     * An answer that is not JSON. {@code endedNormally} is false when the model stopped for length or any
     * reason other than finishing, so the text is cut off and no repair is tried.
     */
    public record Unparsed(String text, boolean endedNormally, String model, int inputTokens, int outputTokens) {
    }

    /** An answered or blocked attempt, or one whose answer was read but unusable ({@code failure} set). */
    public static <T> AttemptResult<T> read(T result, Kind failure, int status, String outcome, String detail) {
        return new AttemptResult<>(result, failure, status, outcome, detail, false, null);
    }

    /** A request that failed before an answer could be read. */
    public static <T> AttemptResult<T> failed(Kind failure, int status, String outcome, String detail,
            boolean interrupted) {
        return new AttemptResult<>(null, failure, status, outcome, detail, interrupted, null);
    }

    /** An answer whose text is not JSON; the gateway decides whether it is repaired, re-asked or unusable. */
    public static <T> AttemptResult<T> unparsed(Unparsed answer, int status, String detail) {
        return new AttemptResult<>(null, Kind.UNUSABLE, status, "unusable", detail, false, answer);
    }
}
