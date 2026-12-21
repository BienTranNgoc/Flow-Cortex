package com.flowcortex.llm.tts;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Self-hosted TTS service settings. The vendor has no key: it is usable exactly when {@code baseUrl} is
 * non-blank (set {@code TTS_BASE_URL}, for example {@code http://tts:8000}). Blank by default, so an
 * unconfigured deployment leaves every {@code tts/} model out of every chain. {@code timeout} bounds one
 * speech request; the service voices on a CPU, so it is generous by default. {@code maxCharsPerRequest} caps
 * the text of one request: longer text is voiced in parts, each with its own {@code timeout} (a non-positive
 * value means 1000).
 */
@ConfigurationProperties("flowcortex.llm.tts")
public record TtsProperties(String baseUrl, Duration timeout, int maxCharsPerRequest) {

    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    static final int DEFAULT_MAX_CHARS_PER_REQUEST = 1000;

    public TtsProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.strip();
        timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        maxCharsPerRequest = maxCharsPerRequest > 0 ? maxCharsPerRequest : DEFAULT_MAX_CHARS_PER_REQUEST;
    }

    boolean hasBaseUrl() {
        return !baseUrl.isEmpty();
    }

    /** The base URL without a trailing slash. */
    String endpoint() {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
