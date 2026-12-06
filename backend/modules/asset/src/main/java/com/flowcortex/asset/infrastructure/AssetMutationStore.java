package com.flowcortex.asset.infrastructure;

import com.flowcortex.asset.domain.AssetRequestRejected;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The write statements of the asset routes. Every one is scoped to the caller's space and to live rows; tag keys
 * are only ever compared through the database's {@code asset_search_fold}, so two labels that fold alike can never
 * disagree between Java and SQL.
 */
@Repository
public class AssetMutationStore {

    /** Most tags one asset holds. */
    public static final int MAX_TAGS = 20;

    /** A live asset as the write routes need it. */
    public record LiveAsset(UUID id, String title, UUID ownerId) {
    }

    /** How many tags an asset holds and whether one of them has the key being added. */
    public record TagState(int count, boolean hasKey) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;

    public AssetMutationStore(NamedParameterJdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Locks the space's live assets among {@code ids} until the transaction ends, in id order so two overlapping
     * requests cannot deadlock. Ids of another space, unknown or in the Trash are absent from the answer.
     */
    public Map<UUID, LiveAsset> lockLive(UUID spaceId, Collection<UUID> ids) {
        Map<UUID, LiveAsset> locked = new LinkedHashMap<>();
        if (ids.isEmpty()) {
            return locked;
        }
        jdbc.query("SELECT id, title, owner_id FROM space_asset "
                + "WHERE space_id = :space AND id IN (:ids) AND deleted_at IS NULL ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("space", spaceId).addValue("ids", ids), rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    locked.put(id, new LiveAsset(id, rs.getString("title"), rs.getObject("owner_id", UUID.class)));
                });
        return locked;
    }

    /**
     * Refuses a tag list holding more than {@value #MAX_TAGS} labels that stay apart once folded.
     *
     * @throws AssetRequestRejected naming {@code tags}
     */
    public void requireWithinTagLimit(List<String> labels) {
        if (labels.isEmpty()) {
            return;
        }
        MapSqlParameterSource params = new MapSqlParameterSource();
        Integer keys = jdbc.queryForObject("SELECT count(DISTINCT asset_search_fold(v.l)) FROM "
                + values(labels, params) + " AS v(l)", params, Integer.class);
        if (keys != null && keys > MAX_TAGS) {
            throw new AssetRequestRejected("tags");
        }
    }

    /**
     * For each typed label, the label the space already shows for its folded key (the first one written on a live
     * asset), or the typed label itself when the space has none.
     */
    public Map<String, String> spaceLabels(UUID spaceId, List<String> labels) {
        Map<String, String> resolved = new HashMap<>();
        if (labels.isEmpty()) {
            return resolved;
        }
        MapSqlParameterSource params = AssetSql.forSpace(spaceId);
        jdbc.query("SELECT v.l AS typed, (SELECT t.label FROM space_asset_tag t JOIN space_asset a ON a.id = t.asset_id "
                + "WHERE " + AssetSql.listable("a") + " AND t.tag_key = asset_search_fold(v.l) "
                + "ORDER BY t.created_at, t.asset_id LIMIT 1) AS existing FROM "
                + values(labels.stream().distinct().toList(), params) + " AS v(l)", params, rs -> {
                    String existing = rs.getString("existing");
                    String typed = rs.getString("typed");
                    resolved.put(typed, existing == null ? typed : existing);
                });
        return resolved;
    }

    /** Sets the columns that are present; an empty one leaves its column alone. */
    public void update(UUID id, UUID spaceId, Optional<String> title, Optional<Boolean> favorite) {
        if (title.isEmpty() && favorite.isEmpty()) {
            return;
        }
        List<String> sets = new ArrayList<>();
        MapSqlParameterSource params = new MapSqlParameterSource("id", id).addValue("space", spaceId);
        title.ifPresent(value -> {
            sets.add("title = :title");
            params.addValue("title", value);
        });
        favorite.ifPresent(value -> {
            sets.add("favorite = :favorite");
            params.addValue("favorite", value);
        });
        jdbc.update("UPDATE space_asset SET " + String.join(", ", sets) + " WHERE id = :id AND space_id = :space",
                params);
    }

    /**
     * Replaces the asset's tags with {@code labels} in request order: each gets a later {@code created_at} than the
     * one before, so the list reads back as sent, and the first label of a folded key wins.
     */
    public void replaceTags(UUID id, UUID spaceId, List<String> labels) {
        jdbc.update("DELETE FROM space_asset_tag WHERE asset_id = :id", new MapSqlParameterSource("id", id));
        Instant base = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (int i = 0; i < labels.size(); i++) {
            jdbc.update("INSERT INTO space_asset_tag (asset_id, space_id, label, created_at) "
                    + "VALUES (:id, :space, :label, :at) ON CONFLICT (asset_id, tag_key) DO NOTHING",
                    new MapSqlParameterSource("id", id).addValue("space", spaceId)
                            .addValue("label", labels.get(i))
                            .addValue("at", Timestamp.from(base.plus(i, ChronoUnit.MICROS))));
        }
    }

    public void setFavorite(UUID spaceId, Collection<UUID> ids, boolean value) {
        jdbc.update("UPDATE space_asset SET favorite = :value WHERE space_id = :space AND id IN (:ids)",
                new MapSqlParameterSource("value", value).addValue("space", spaceId).addValue("ids", ids));
    }

    /** The tag count of each asset and whether it already holds the key of {@code label}; assets without tags are absent. */
    public Map<UUID, TagState> tagStates(Collection<UUID> ids, String label) {
        Map<UUID, TagState> states = new HashMap<>();
        jdbc.query("SELECT asset_id, count(*) AS n, bool_or(tag_key = asset_search_fold(:label)) AS has_key "
                + "FROM space_asset_tag WHERE asset_id IN (:ids) GROUP BY asset_id",
                new MapSqlParameterSource("label", label).addValue("ids", ids), rs -> {
                    states.put(rs.getObject("asset_id", UUID.class),
                            new TagState(rs.getInt("n"), rs.getBoolean("has_key")));
                });
        return states;
    }

    /** Adds the label to each asset; one that already holds its key is left as it is. */
    public void insertTag(UUID spaceId, Collection<UUID> ids, String label) {
        jdbc.update("INSERT INTO space_asset_tag (asset_id, space_id, label, created_at) "
                + "SELECT a.id, a.space_id, CAST(:label AS text), :at FROM space_asset a "
                + "WHERE a.space_id = :space AND a.id IN (:ids) "
                + "ON CONFLICT (asset_id, tag_key) DO NOTHING",
                new MapSqlParameterSource("space", spaceId).addValue("label", label).addValue("ids", ids)
                        .addValue("at", Timestamp.from(clock.instant())));
    }

    /** Removes the label's folded key from each asset; an asset without it is untouched. */
    public void deleteTag(UUID spaceId, Collection<UUID> ids, String label) {
        jdbc.update("DELETE FROM space_asset_tag WHERE space_id = :space AND asset_id IN (:ids) "
                + "AND tag_key = asset_search_fold(:label)",
                new MapSqlParameterSource("space", spaceId).addValue("ids", ids).addValue("label", label));
    }

    /** Puts the live assets in the Trash and returns the ids it changed. */
    public List<UUID> markTrashed(UUID spaceId, Collection<UUID> ids, UUID by) {
        return jdbc.queryForList("UPDATE space_asset SET deleted_at = :now, deleted_by = :by "
                + "WHERE space_id = :space AND id IN (:ids) AND deleted_at IS NULL RETURNING id",
                new MapSqlParameterSource("now", Timestamp.from(clock.instant())).addValue("by", by)
                        .addValue("space", spaceId).addValue("ids", ids),
                UUID.class);
    }

    /** {@code (VALUES (CAST(:l0 AS text)), ...)} with each label bound; the labels are never part of the text. */
    private static String values(List<String> labels, MapSqlParameterSource params) {
        StringBuilder sql = new StringBuilder("(VALUES ");
        for (int i = 0; i < labels.size(); i++) {
            sql.append(i == 0 ? "" : ", ").append("(CAST(:l").append(i).append(" AS text))");
            params.addValue("l" + i, labels.get(i));
        }
        return sql.append(")").toString();
    }
}
