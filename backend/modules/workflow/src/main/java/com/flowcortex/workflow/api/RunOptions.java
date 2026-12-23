package com.flowcortex.workflow.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What the member chose when starting a run, kept on the run for its steps: {@code voice} is {@code female} or
 * {@code male}; {@code sales} is {@code null} for a plain dub.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RunOptions(String voice, Sales sales) {

    public static final RunOptions DEFAULTS = new RunOptions("female", null);

    /** The product a dub sells, its price in whole VND and its offer; each {@code null} when not given, never all three. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Sales(String product, Long price, String offer) {
    }
}
