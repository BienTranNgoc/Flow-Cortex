package com.flowcortex.cvcheck.infrastructure;

import java.time.Instant;
import java.util.List;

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
        float[] embedding) {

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
                null);
    }

    public JobPosting withEmbedding(float[] vector) {
        return new JobPosting(source, externalId, title, company, location, salary, workMode, tags, description,
                applyUrl, publishedAt, vector);
    }
}
