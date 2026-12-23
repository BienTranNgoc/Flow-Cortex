package com.flowcortex.workflow.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The statements behind a workflow's delete, restore and purge. Restore and purge are scoped by the Trash entry's
 * owner and by the trashed state, so a row that is live, already purged or another owner's is never touched.
 */
@Repository
public class WorkflowTrashStore {

    /** Rows that belong to the definition alone; children before the rows they reference. */
    private static final List<String> OWNED_TABLES = List.of("workflow_version_pin", "workflow_version",
            "workflow_step", "workflow_data_store", "workflow_schedule", "workflow_bookmark", "workflow_review",
            "workflow_rating_total", "workflow_discovery_stats", "workflow_link_grant", "workflow_access_log",
            "workflow_visibility_audit");

    /** A schedule this delete stopped. */
    public record PausedSchedule(UUID id, UUID ownerId) {
    }

    /** A review image in the object store, released once its row is gone. */
    public record ReviewImage(String bucket, String objectKey, String contentType, long sizeBytes) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public WorkflowTrashStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Pauses every member's active schedule of the workflow. */
    public List<PausedSchedule> pauseSchedules(UUID workflowId, String reason, Instant now) {
        return jdbc.query("UPDATE workflow_schedule SET status = 'paused', paused_at = :now, next_run_at = NULL, "
                + "pause_reason = :reason, updated_at = :now WHERE workflow_id = :id AND status = 'active' "
                + "RETURNING id, owner_id",
                byId(workflowId).addValue("reason", reason).addValue("now", Timestamp.from(now)),
                (rs, row) -> new PausedSchedule(rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class)));
    }

    /** Locks the owner's trashed workflow until the transaction ends; false when it is missing, live or purged. */
    public boolean lockTrashed(UUID id, UUID ownerId) {
        return !jdbc.queryForList("SELECT id FROM workflow WHERE id = :id AND owner_id = :owner "
                + "AND deleted_at IS NOT NULL AND purged_at IS NULL FOR UPDATE", byId(id).addValue("owner", ownerId),
                UUID.class).isEmpty();
    }

    /** Makes the locked workflow live again, private, with no share key and nobody let in through an old one. */
    public void restorePrivate(UUID id, Instant now) {
        jdbc.update("INSERT INTO workflow_visibility_audit (id, workflow_id, changed_by, from_visibility, "
                + "to_visibility, triggered_by, created_at) SELECT gen_random_uuid(), id, owner_id, visibility, "
                + "'private', 'owner', :now FROM workflow WHERE id = :id AND visibility <> 'private'",
                byId(id).addValue("now", Timestamp.from(now)));
        jdbc.update("UPDATE workflow SET deleted_at = NULL, visibility = 'private', is_shared = false, "
                + "unlisted_key = NULL, unlisted_key_generated_at = NULL, unlisted_key_expires_at = NULL, "
                + "updated_at = :now WHERE id = :id", byId(id).addValue("now", Timestamp.from(now)));
        jdbc.update("DELETE FROM workflow_link_grant WHERE workflow_id = :id", byId(id));
    }

    /** Whether a run of the workflow, by any member, has not ended yet. */
    public boolean hasLiveRun(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM workflow_run "
                + "WHERE workflow_id = :id AND status NOT IN ('completed', 'error', 'cancelled'))", byId(id),
                Boolean.class));
    }

    public List<ReviewImage> reviewImages(UUID id) {
        return jdbc.query("SELECT i.bucket, i.object_key, i.content_type, i.size_bytes FROM workflow_review_image i "
                + "JOIN workflow_review r ON r.id = i.review_id WHERE r.workflow_id = :id", byId(id),
                (rs, row) -> new ReviewImage(rs.getString("bucket"), rs.getString("object_key"),
                        rs.getString("content_type"), rs.getLong("size_bytes")));
    }

    /**
     * Deletes the definition and everything only it owns. The row goes too unless something that outlives it names
     * it; then it stays, purged, so the history still shows its name.
     *
     * @return whether the row itself was deleted
     */
    public boolean purge(UUID id, Instant now) {
        jdbc.update("UPDATE workflow SET purged_at = :now, published_version_id = NULL, visibility = 'private', "
                + "is_shared = false, unlisted_key = NULL, unlisted_key_generated_at = NULL, "
                + "unlisted_key_expires_at = NULL, cover_asset_id = NULL, sample_run_id = NULL, "
                + "sample_hash = NULL, input_form = NULL WHERE id = :id",
                byId(id).addValue("now", Timestamp.from(now)));
        for (String table : OWNED_TABLES) {
            jdbc.update("DELETE FROM " + table + " WHERE workflow_id = :id", byId(id));
        }
        return jdbc.update("DELETE FROM workflow w WHERE w.id = :id "
                + "AND NOT EXISTS (SELECT 1 FROM workflow_run r WHERE r.workflow_id = w.id) "
                + "AND NOT EXISTS (SELECT 1 FROM batch_run b WHERE b.workflow_id = w.id) "
                + "AND NOT EXISTS (SELECT 1 FROM workflow_schedule_fire f WHERE f.workflow_id = w.id) "
                + "AND NOT EXISTS (SELECT 1 FROM workflow c WHERE c.forked_from_id = w.id) "
                + "AND NOT EXISTS (SELECT 1 FROM workflow_report p WHERE p.workflow_id = w.id) "
                + "AND NOT EXISTS (SELECT 1 FROM workflow_moderation_action m WHERE m.workflow_id = w.id)",
                byId(id)) == 1;
    }

    private static MapSqlParameterSource byId(UUID id) {
        return new MapSqlParameterSource("id", id);
    }
}
