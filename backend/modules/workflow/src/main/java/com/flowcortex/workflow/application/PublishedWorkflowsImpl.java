package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.PublishedWorkflows;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class PublishedWorkflowsImpl implements PublishedWorkflows {

    private final MarketplaceQueries queries;

    PublishedWorkflowsImpl(MarketplaceQueries queries) {
        this.queries = queries;
    }

    @Override
    public List<PublishedWorkflow> of(UUID ownerId, Instant beforeAt, UUID beforeId, int limit) {
        return queries.publishedBy(ownerId, beforeAt, beforeId, limit);
    }

    @Override
    public long count(UUID ownerId) {
        return queries.countPublishedBy(ownerId);
    }

    @Override
    public Map<UUID, String> names(Collection<UUID> ids) {
        return queries.publishedNames(ids);
    }
}
