package com.flowcortex.llm.gateway;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How the chat walks its model chain: {@code attempts} per model with {@code retryWaits} between them.
 * {@code defaultModel} is the model, or the comma-separated models in order, asked while no chain is set.
 */
@ConfigurationProperties("flowcortex.llm.chat")
public record ChatChainProperties(String defaultModel, int attempts, List<Duration> retryWaits) {

    public ChatChainProperties {
        retryWaits = retryWaits == null ? List.of() : List.copyOf(retryWaits);
        if (defaultModel == null || defaultModel.isBlank()) {
            throw new IllegalArgumentException("flowcortex.llm.chat.default-model must not be blank");
        }
        if (attempts < 1) {
            throw new IllegalArgumentException("flowcortex.llm.chat.attempts must be at least 1, got " + attempts);
        }
        if (retryWaits.size() != attempts - 1) {
            throw new IllegalArgumentException("flowcortex.llm.chat.retry-waits needs " + (attempts - 1)
                    + " waits between " + attempts + " attempts, got " + retryWaits.size());
        }
        if (retryWaits.stream().anyMatch(Duration::isNegative)) {
            throw new IllegalArgumentException("flowcortex.llm.chat.retry-waits must not be negative");
        }
    }
}
