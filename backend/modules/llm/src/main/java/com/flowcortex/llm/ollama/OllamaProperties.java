package com.flowcortex.llm.ollama;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Ollama settings. Ollama has no key: the vendor is usable exactly when {@code baseUrl} is non-blank (set
 * {@code OLLAMA_BASE_URL}, for example {@code http://ollama:11434/v1}). Blank by default, so an unconfigured
 * deployment leaves every {@code ollama/} model out of every chain. {@code textTimeout} is how long one
 * {@code llm.text} call waits for an answer (default 110 s, under the step's 2 minute ceiling): a CPU-hosted
 * model is slow. {@code contextLength} is the window the server runs its models with, in tokens (its own
 * {@code OLLAMA_CONTEXT_LENGTH}, default 16384 here): a request that may not fit it is refused, so it must not be
 * higher than the server's.
 */
@ConfigurationProperties("flowcortex.llm.ollama")
public record OllamaProperties(String baseUrl, Duration textTimeout, int contextLength) {

    static final Duration DEFAULT_TEXT_TIMEOUT = Duration.ofSeconds(110);

    static final int DEFAULT_CONTEXT_LENGTH = 16_384;

    @ConstructorBinding
    public OllamaProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
        textTimeout = textTimeout == null ? DEFAULT_TEXT_TIMEOUT : textTimeout;
        contextLength = contextLength <= 0 ? DEFAULT_CONTEXT_LENGTH : contextLength;
    }

    public OllamaProperties(String baseUrl, Duration textTimeout) {
        this(baseUrl, textTimeout, 0);
    }

    public OllamaProperties(String baseUrl) {
        this(baseUrl, null);
    }

    boolean hasBaseUrl() {
        return !baseUrl.isEmpty();
    }

    /** The base URL without a trailing slash. */
    String endpoint() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
