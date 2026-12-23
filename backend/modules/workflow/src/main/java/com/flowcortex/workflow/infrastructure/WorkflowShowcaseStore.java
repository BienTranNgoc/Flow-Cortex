package com.flowcortex.workflow.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The cover and the sample run of a workflow. */
@Repository
public class WorkflowShowcaseStore {

    /**
     * {@code sampleRunId} is null when no run is pinned or the pinned one is deleted or no longer completed;
     * {@code sampleHash} is the hash of the content the owner confirmed.
     */
    public record ShowcaseRow(UUID workflowId, UUID ownerId, UUID coverAssetId, UUID sampleRunId, String sampleHash) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public WorkflowShowcaseStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The live workflows among {@code ids} that have a cover or a usable sample. */
    public List<ShowcaseRow> find(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT w.id, w.owner_id, w.cover_asset_id, r.id AS run_id, w.sample_hash FROM workflow w "
                + "LEFT JOIN workflow_run r ON r.id = w.sample_run_id AND r.workflow_id = w.id "
                + "AND r.owner_id = w.owner_id AND r.status = 'completed' AND r.deleted_at IS NULL "
                + "WHERE w.id IN (:ids) AND w.deleted_at IS NULL AND (w.cover_asset_id IS NOT NULL OR r.id IS NOT NULL)",
                new MapSqlParameterSource("ids", ids),
                (rs, row) -> new ShowcaseRow(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
                        rs.getObject("cover_asset_id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getString("sample_hash")));
    }

    /** Sets the cover; null removes it. */
    public void setCover(UUID workflowId, UUID assetId) {
        jdbc.update("UPDATE workflow SET cover_asset_id = :asset WHERE id = :id",
                new MapSqlParameterSource("id", workflowId).addValue("asset", assetId, java.sql.Types.OTHER));
    }

    /** Pins the run as the sample with the hash of the confirmed content; null for both unpins. */
    public void setSample(UUID workflowId, UUID runId, String hash) {
        jdbc.update("UPDATE workflow SET sample_run_id = :run, sample_hash = :hash WHERE id = :id",
                new MapSqlParameterSource("id", workflowId).addValue("run", runId, java.sql.Types.OTHER)
                        .addValue("hash", hash, java.sql.Types.VARCHAR));
    }
}
