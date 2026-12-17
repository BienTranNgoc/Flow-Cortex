package com.flowcortex.llm.api;

import java.util.Optional;

/**
 * Produces fixed-dimension dense vector embeddings for semantic retrieval (RAG).
 *
 * <p>Never throws for provider or network failures: when unconfigured, given blank input, or when the
 * upstream call fails, {@link #embed(String, String)} returns {@link Optional#empty()} so callers can
 * fall back cleanly to lexical retrieval.
 */
public interface LlmEmbeddingClient {

    /**
     * Embeds {@code text} into a dense vector tuned for {@code taskType}
     * (e.g. {@code "RETRIEVAL_DOCUMENT"} or {@code "RETRIEVAL_QUERY"}).
     */
    Optional<float[]> embed(String text, String taskType);

    /** Whether a provider key is configured for embedding calls. */
    boolean configured();
}
