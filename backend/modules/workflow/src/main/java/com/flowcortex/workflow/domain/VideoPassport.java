package com.flowcortex.workflow.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * The public record of one finished dub run. Only the two switches ever change, and only the changed one is
 * written, so two tabs changing one switch each do not undo one another.
 */
@Entity
@DynamicUpdate
@Table(name = "video_passport")
public class VideoPassport {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "code", nullable = false, updatable = false)
    private String code;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot", nullable = false, updatable = false)
    private String snapshot;

    @Column(name = "sha256", nullable = false, updatable = false)
    private String sha256;

    @Column(name = "bytes", nullable = false, updatable = false)
    private long bytes;

    @Column(name = "show_lines", nullable = false)
    private boolean showLines;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected VideoPassport() {
    }

    public VideoPassport(UUID id, UUID runId, String code, String snapshot, String sha256, long bytes,
            boolean showLines, Instant createdAt) {
        this.id = id;
        this.runId = runId;
        this.code = code;
        this.snapshot = snapshot;
        this.sha256 = sha256;
        this.bytes = bytes;
        this.showLines = showLines;
        this.enabled = true;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRunId() {
        return runId;
    }

    public String getCode() {
        return code;
    }

    public String getSnapshot() {
        return snapshot;
    }

    public String getSha256() {
        return sha256;
    }

    public long getBytes() {
        return bytes;
    }

    public boolean isShowLines() {
        return showLines;
    }

    public void setShowLines(boolean showLines) {
        this.showLines = showLines;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
