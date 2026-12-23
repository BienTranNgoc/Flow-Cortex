package com.flowcortex.workflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A member's Vietnamese wording for a Chinese phrase: remembered for later dubs, or declined. */
@Entity
@Table(name = "dub_rule")
public class DubRule {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "zh", nullable = false, updatable = false)
    private String zh;

    @Column(name = "vi", nullable = false, updatable = false)
    private String vi;

    @Column(name = "declined", nullable = false)
    private boolean declined;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected DubRule() {
    }

    public DubRule(UUID id, UUID ownerId, String zh, String vi, boolean declined, Instant createdAt) {
        this.id = id;
        this.ownerId = ownerId;
        this.zh = zh;
        this.vi = vi;
        this.declined = declined;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public String getZh() {
        return zh;
    }

    public String getVi() {
        return vi;
    }

    public boolean isDeclined() {
        return declined;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
