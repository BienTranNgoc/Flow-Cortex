package com.flowcortex.workflow.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What one member has in the catalogue of published public workflows. Drafts, private, unlisted, moderated and
 * deleted workflows are never returned nor counted.
 */
public interface PublishedWorkflows {

    record PublishedWorkflow(UUID id, String name, Instant publishedAt) {
    }

    /**
     * Up to {@code limit} workflows, last published first, ties by id descending.
     *
     * @param beforeAt with {@code beforeId}, the last item already read; both null read from the top
     */
    List<PublishedWorkflow> of(UUID ownerId, Instant beforeAt, UUID beforeId, int limit);

    long count(UUID ownerId);
}
