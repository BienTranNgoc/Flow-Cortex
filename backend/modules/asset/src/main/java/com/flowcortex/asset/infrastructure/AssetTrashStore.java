package com.flowcortex.asset.infrastructure;

import com.flowcortex.asset.domain.SourceType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The statements of the asset Trash provider. Every one is scoped by the Trash entry's owner and by the trashed
 * state, so a row that is live, gone or another owner's is never touched.
 */
@Repository
public class AssetTrashStore {

    /** A trashed asset as the purge needs it; {@code runId} is null when {@code source} is {@code library}. */
    public record TrashedAsset(UUID id, UUID spaceId, String source, UUID runId, String bucket, String objectKey) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public AssetTrashStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Makes the owner's trashed asset live again; false when no such row exists, so the caller answers gone. */
    public boolean restore(UUID id, UUID ownerId) {
        return jdbc.update("UPDATE space_asset SET deleted_at = NULL, deleted_by = NULL "
                + "WHERE id = :id AND owner_id = :owner AND deleted_at IS NOT NULL",
                new MapSqlParameterSource("id", id).addValue("owner", ownerId)) == 1;
    }

    /** Locks the owner's trashed asset until the transaction ends; empty when it is missing, live or another's. */
    public Optional<TrashedAsset> lockTrashed(UUID id, UUID ownerId) {
        List<TrashedAsset> rows = jdbc.query("SELECT id, space_id, source, run_id, bucket, object_key "
                + "FROM space_asset WHERE id = :id AND owner_id = :owner AND deleted_at IS NOT NULL FOR UPDATE",
                new MapSqlParameterSource("id", id).addValue("owner", ownerId),
                (rs, row) -> new TrashedAsset(rs.getObject("id", UUID.class), rs.getObject("space_id", UUID.class),
                        rs.getString("source"), rs.getObject("run_id", UUID.class), rs.getString("bucket"),
                        rs.getString("object_key")));
        return rows.stream().findFirst();
    }

    /** Whether the registry still has to register this run's outputs or inputs, which may insert the asset again. */
    public boolean registrationPending(UUID runId, SourceType sourceType) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM space_asset_registration "
                + "WHERE source_type = :type AND source_id = :run AND status = 'pending')",
                new MapSqlParameterSource("type", sourceType.column()).addValue("run", runId), Boolean.class));
    }

    /** Deletes the row; its tags go with it through the foreign key. */
    public void delete(UUID id) {
        jdbc.update("DELETE FROM space_asset WHERE id = :id", new MapSqlParameterSource("id", id));
    }
}
