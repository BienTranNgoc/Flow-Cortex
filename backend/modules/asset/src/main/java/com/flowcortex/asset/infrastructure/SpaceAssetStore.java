package com.flowcortex.asset.infrastructure;

import com.flowcortex.asset.api.SpaceAssetFile;
import com.flowcortex.asset.api.SpaceAssetSummary;
import com.flowcortex.asset.domain.NewSpaceAsset;
import com.flowcortex.media.api.StoredDriveFile;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Library assets. Uniqueness of the stored file and of the object is enforced by the table's two unique keys. */
@Repository
public class SpaceAssetStore {

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public SpaceAssetStore(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Inserts the asset; false when either unique key already holds one, in which case the existing row is untouched. */
    public boolean insertIfAbsent(NewSpaceAsset asset) {
        return jdbc.update("INSERT INTO space_asset (id, space_id, owner_id, media_asset_id, source, kind, title, "
                + "title_base, title_version, bucket, object_key, mime_type, bytes, run_id, run_step_id, "
                + "workflow_id, workflow_name, created_at) "
                + "VALUES (:id, :space, :owner, :media, :source, :kind, :title, :base, :version, :bucket, :key, "
                + ":mime, :bytes, :run, :step, :workflow, :workflowName, :now) ON CONFLICT DO NOTHING",
                new MapSqlParameterSource("id", asset.id())
                        .addValue("space", asset.spaceId())
                        .addValue("owner", asset.ownerId())
                        .addValue("media", asset.mediaAssetId())
                        .addValue("source", asset.source())
                        .addValue("kind", asset.kind())
                        .addValue("title", asset.title())
                        .addValue("base", asset.titleBase())
                        .addValue("version", asset.titleVersion())
                        .addValue("bucket", asset.bucket())
                        .addValue("key", asset.objectKey())
                        .addValue("mime", asset.mimeType())
                        .addValue("bytes", asset.bytes())
                        .addValue("run", asset.runId())
                        .addValue("step", asset.runStepId())
                        .addValue("workflow", asset.workflowId())
                        .addValue("workflowName", asset.workflowName())
                        .addValue("now", Timestamp.from(clock.instant()))) == 1;
    }

    /** What the locked insert of a direct upload did. */
    public enum InsertOutcome {
        INSERTED,
        /** The upload already is an asset; nothing was written. */
        EXISTS,
        /** It would pass the space's upload storage limit; nothing was written. */
        FULL
    }

    /** The asset one upload already became. */
    public record LibraryUpload(UUID id, boolean trashed) {
    }

    /**
     * Inserts a direct upload unless the space's direct uploads would then pass {@code maxBytes}. The check and
     * the insert run under a per-space advisory lock, so parallel saves cannot all pass the check.
     */
    @Transactional
    public InsertOutcome insertUploadWithinQuota(NewSpaceAsset asset, long maxBytes) {
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext(:key))",
                new MapSqlParameterSource("key", "asset-upload:" + asset.spaceId()));
        if (existsByMediaAssetId(asset.mediaAssetId())) {
            return InsertOutcome.EXISTS;
        }
        if (asset.bytes() > maxBytes - uploadedBytes(asset.spaceId())) {
            return InsertOutcome.FULL;
        }
        return insertIfAbsent(asset) ? InsertOutcome.INSERTED : InsertOutcome.EXISTS;
    }

    /** The bytes the space's direct uploads hold, those in the Trash and those found missing included. */
    public long uploadedBytes(UUID spaceId) {
        Long bytes = jdbc.queryForObject("SELECT COALESCE(sum(bytes), 0) FROM space_asset "
                + "WHERE space_id = :space AND source = 'library'",
                new MapSqlParameterSource("space", spaceId), Long.class);
        return bytes == null ? 0 : bytes;
    }

    /** The owner's direct upload made from upload {@code mediaAssetId} in this space, live or in the Trash. */
    public Optional<LibraryUpload> findLibraryUpload(UUID spaceId, UUID ownerId, UUID mediaAssetId) {
        return jdbc.query("SELECT id, deleted_at IS NOT NULL AS trashed FROM space_asset WHERE space_id = :space "
                + "AND owner_id = :owner AND media_asset_id = :media AND source = 'library'",
                new MapSqlParameterSource("space", spaceId).addValue("owner", ownerId)
                        .addValue("media", mediaAssetId),
                (rs, row) -> new LibraryUpload(rs.getObject("id", UUID.class), rs.getBoolean("trashed")))
                .stream().findFirst();
    }

    /**
     * The stored file of a direct upload, live or in the Trash, its row locked until the transaction ends; empty
     * when the row is gone.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<StoredDriveFile> lockLibraryFile(UUID id) {
        return jdbc.query("SELECT bucket, object_key, mime_type, bytes, kind FROM space_asset "
                + "WHERE id = :id AND source = 'library' FOR UPDATE", new MapSqlParameterSource("id", id),
                (rs, row) -> {
                    String key = rs.getString("object_key");
                    return new StoredDriveFile(rs.getString("bucket"), key, key.substring(key.lastIndexOf('/') + 1),
                            rs.getString("mime_type"), rs.getLong("bytes"), rs.getString("kind"));
                }).stream().findFirst();
    }

    /** Whether the stored file already is a library asset. */
    public boolean existsByMediaAssetId(UUID mediaAssetId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM space_asset WHERE media_asset_id = :id)",
                new MapSqlParameterSource("id", mediaAssetId), Boolean.class));
    }

    /** Whether an asset points at this very object, as opposed to another copy of the same stored file. */
    public boolean pointsAtObject(String bucket, String objectKey) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM space_asset WHERE bucket = :bucket AND object_key = :key)",
                new MapSqlParameterSource("bucket", bucket).addValue("key", objectKey), Boolean.class));
    }

    /** The space's live assets among {@code ids}; ids of another space, unknown or in the Trash are absent. */
    public List<SpaceAssetSummary> findInSpace(UUID spaceId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT id, kind, title, mime_type FROM space_asset WHERE space_id = :space AND id IN (:ids) "
                + "AND deleted_at IS NULL",
                new MapSqlParameterSource("space", spaceId).addValue("ids", ids),
                (rs, row) -> new SpaceAssetSummary(rs.getObject("id", UUID.class), rs.getString("kind"),
                        rs.getString("title"), rs.getString("mime_type")));
    }

    /** The stored file of a live image of the space; empty for any other id. */
    public Optional<SpaceAssetFile> imageFile(UUID spaceId, UUID assetId) {
        return jdbc.query("SELECT bucket, object_key FROM space_asset WHERE space_id = :space AND id = :id "
                + "AND kind = 'image' AND deleted_at IS NULL",
                new MapSqlParameterSource("space", spaceId).addValue("id", assetId),
                (rs, row) -> new SpaceAssetFile(rs.getString("bucket"), rs.getString("object_key")))
                .stream().findFirst();
    }

    /** The title version of an output asset this run already wrote, or empty when it wrote none. */
    public OptionalInt runTitleVersion(UUID runId) {
        List<Integer> versions = jdbc.queryForList(
                "SELECT title_version FROM space_asset WHERE run_id = :run AND source = 'run' LIMIT 1",
                new MapSqlParameterSource("run", runId), Integer.class);
        return versions.isEmpty() ? OptionalInt.empty() : OptionalInt.of(versions.get(0));
    }

    /** The highest title version among the space's output assets with this base, ignoring one run; 0 when none. */
    public int maxRunTitleVersion(UUID spaceId, String titleBase, UUID excludingRunId) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(title_version), 0) FROM space_asset "
                + "WHERE source = 'run' AND space_id = :space AND title_base = :base AND run_id <> :run",
                new MapSqlParameterSource("space", spaceId)
                        .addValue("base", titleBase)
                        .addValue("run", excludingRunId),
                Integer.class);
        return max == null ? 0 : max;
    }
}
