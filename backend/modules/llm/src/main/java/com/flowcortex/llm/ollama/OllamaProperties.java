package com.flowcortex.llm.ollama;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Ollama settings. Ollama has no key: the vendor is usable exactly when {@code baseUrl} is non-blank (set
 * {@code OLLAMA_BASE_URL}, for example {@code http://ollama:11434/v1}). Blank by default, so an unconfigured
 * deployment leaves every {@code ollama/} model out of every chain. {@code textTimeout} is how long one
 * {@code llm.text} call waits for an answer (default 110 s, under the step's 2 minute ceiling): a CPU-hosted
 * model is slow.
 */
@ConfigurationProperties("flowcortex.llm.ollama")
public record OllamaProperties(String baseUrl, Duration textTimeout) {

    static final Duration DEFAULT_TEXT_TIMEOUT = Duration.ofSeconds(110);

    @ConstructorBinding
    public OllamaProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
        textTimeout = textTimeout == null ? DEFAULT_TEXT_TIMEOUT : textTimeout;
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
