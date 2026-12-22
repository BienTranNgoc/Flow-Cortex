package com.flowcortex.llm.api;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Which model makes text embeddings and how an Ollama embedding call is shaped.
 *
 * @param model     the embedding model key; a key starting {@code ollama/} embeds on Ollama, any other on Gemini
 *                  (default {@code gemini-embedding-001})
 * @param timeout   how long one Ollama embedding call waits for an answer (default 60 s: a CPU-hosted model
 *                  loads slowly on its first call)
 * @param maxChars  the longest text sent to Ollama in one piece, cut beyond it (default 2000)
 * @param batchSize the most texts one Ollama request carries (default 16)
 */
@ConfigurationProperties("flowcortex.llm.embedding")
public record EmbeddingProperties(String model, Duration timeout, int maxChars, int batchSize) {

    public static final String DEFAULT_MODEL = "gemini-embedding-001";

    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);

    static final int DEFAULT_MAX_CHARS = 2000;

    static final int DEFAULT_BATCH_SIZE = 16;

    @ConstructorBinding
    public EmbeddingProperties {
        model = model == null || model.isBlank() ? DEFAULT_MODEL : model.strip();
        timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
        maxChars = maxChars <= 0 ? DEFAULT_MAX_CHARS : maxChars;
        batchSize = batchSize <= 0 ? DEFAULT_BATCH_SIZE : batchSize;
    }

    public EmbeddingProperties(String model) {
        this(model, null, 0, 0);
    }
}
