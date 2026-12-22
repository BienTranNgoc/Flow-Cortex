package com.flowcortex.llm.api;

import java.util.ArrayList;
import java.util.List;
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

    /**
     * Embeds every text, answering one entry per text in the same order; an entry is empty where that text
     * could not be embedded. Never throws for a provider problem. The default embeds one by one; a client that
     * can batch overrides it.
     */
    default List<Optional<float[]>> embedAll(List<String> texts, String taskType) {
        List<Optional<float[]>> out = new ArrayList<>(texts.size());
        for (String text : texts) {
            out.add(embed(text, taskType));
        }
        return out;
    }

    /**
     * The most texts one {@link #embedAll} call sends in one provider request. A caller with a time budget hands
     * over at most this many texts per call and checks its budget between calls. The default, 1, suits a client
     * that embeds one text per request.
     */
    default int batchSize() {
        return 1;
    }

    /** Whether the provider this client embeds with is configured (a key, or a base URL). */
    boolean configured();

    /**
     * The model key that makes the vectors, exactly as configured (for example {@code gemini-embedding-001} or
     * {@code ollama/bge-m3}). It is the tag a stored vector carries, so vectors of two models are never mixed.
     */
    String model();
}
