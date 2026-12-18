package com.flowcortex.llm.ollama;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Ollama settings. Ollama has no key: the vendor is usable exactly when {@code baseUrl} is non-blank (set
 * {@code OLLAMA_BASE_URL}, for example {@code http://ollama:11434/v1}). Blank by default, so an unconfigured
 * deployment leaves every {@code ollama/} model out of every chain.
 */
@ConfigurationProperties("flowcortex.llm.ollama")
public record OllamaProperties(String baseUrl) {

    public OllamaProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
    }

    boolean hasBaseUrl() {
        return !baseUrl.isEmpty();
    }

    /** The base URL without a trailing slash. */
    String endpoint() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
