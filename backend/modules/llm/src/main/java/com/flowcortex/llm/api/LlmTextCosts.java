package com.flowcortex.llm.api;

import java.math.BigDecimal;
import java.util.Optional;

/** What text tokens cost at the prices in force now. */
public interface LlmTextCosts {

    /**
     * The credits, markup included and not rounded up to a whole credit, that the tokens of {@code model} cost.
     * Empty when the model is not described or a direction that has tokens has no price.
     */
    Optional<BigDecimal> credits(String model, long inputTokens, long outputTokens);
}
