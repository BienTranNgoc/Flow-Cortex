package com.flowcortex.cvcheck.infrastructure;

import java.time.Instant;
import java.util.List;

/**
 * A job posting. {@code embedding} is its vector and {@code embeddingModel} the model key that made it; the two
 * are always set together, and a vector with no model is one stored before models were recorded.
 */
public record JobPosting(
        String source,
        String externalId,
        String title,
        String company,
        String location,
        String salary,
        String workMode,
        List<String> tags,
        String description,
        String applyUrl,
        Instant publishedAt,
        float[] embedding,
        String embeddingModel) {

    public JobPosting(
            String source,
            String externalId,
            String title,
            String company,
            String location,
            String salary,
            String workMode,
            List<String> tags,
            String description,
            String applyUrl,
            Instant publishedAt) {
        this(source, externalId, title, company, location, salary, workMode, tags, description, applyUrl, publishedAt,
                null, null);
    }

    /** A posting carrying a vector whose model is not known. */
    public JobPosting(
            String source,
            String externalId,
            String title,
            String company,
            String location,
            String salary,
            String workMode,
            List<String> tags,
            String description,
            String applyUrl,
            Instant publishedAt,
            float[] embedding) {
        this(source, externalId, title, company, location, salary, workMode, tags, description, applyUrl, publishedAt,
                embedding, null);
    }

    /** This posting with {@code vector} made by {@code model}; a null vector clears both. */
    public JobPosting withEmbedding(float[] vector, String model) {
        return new JobPosting(source, externalId, title, company, location, salary, workMode, tags, description,
                applyUrl, publishedAt, vector, vector == null ? null : model);
    }
}
