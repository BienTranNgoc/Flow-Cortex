package com.flowcortex.workflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** What the AI service's one answer for a reviewed run came to. */
@Entity
@Table(name = "dub_rule_suggestion")
public class DubRuleSuggestion {

    @Id
    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "failed", nullable = false, updatable = false)
    private boolean failed;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "pairs", nullable = false, updatable = false)
    private String pairs;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected DubRuleSuggestion() {
    }

    public DubRuleSuggestion(UUID runId, boolean failed, String pairs, Instant createdAt) {
        this.runId = runId;
        this.failed = failed;
        this.pairs = pairs;
        this.createdAt = createdAt;
    }

    public UUID getRunId() {
        return runId;
    }

    public boolean isFailed() {
        return failed;
    }

    /** {@code [{zh, vi}]}, empty when {@link #isFailed()} or when no pair passed the checks. */
    public String getPairs() {
        return pairs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
