package com.flowcortex.cvcheck.infrastructure;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CvJobPostingRepository {

    private final NamedParameterJdbcTemplate jdbc;

    CvJobPostingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int upsertForRole(String roleKey, List<JobPosting> postings, Instant syncedAt) {
        if (postings.isEmpty()) {
            return 0;
        }
        String sql = """
                INSERT INTO cv_job_postings
                    (source, external_id, role_key, title, company, location, salary,
                     work_mode, tags, description, apply_url, published_at, synced_at, embedding,
                     embedding_model)
                VALUES
                    (:source, :externalId, :roleKey, :title, :company, :location, :salary,
                     :workMode, :tags, :description, :applyUrl, :publishedAt, :syncedAt,
                     CAST(:embedding AS real[]), :embeddingModel)
                ON CONFLICT (source, external_id, role_key) DO UPDATE SET
                    title = EXCLUDED.title,
                    company = EXCLUDED.company,
                    location = EXCLUDED.location,
                    salary = EXCLUDED.salary,
                    work_mode = EXCLUDED.work_mode,
                    tags = EXCLUDED.tags,
                    description = EXCLUDED.description,
                    apply_url = EXCLUDED.apply_url,
                    published_at = EXCLUDED.published_at,
                    synced_at = EXCLUDED.synced_at,
                    embedding = COALESCE(EXCLUDED.embedding, cv_job_postings.embedding),
                    embedding_model = CASE WHEN EXCLUDED.embedding IS NULL THEN cv_job_postings.embedding_model
                                           ELSE EXCLUDED.embedding_model END
                """;
        Timestamp syncedTs = Timestamp.from(syncedAt);
        MapSqlParameterSource[] batch = postings.stream()
                .map(p -> new MapSqlParameterSource()
                        .addValue("source", p.source())
                        .addValue("externalId", p.externalId())
                        .addValue("roleKey", roleKey)
                        .addValue("title", p.title())
                        .addValue("company", p.company())
                        .addValue("location", p.location())
                        .addValue("salary", p.salary())
                        .addValue("workMode", p.workMode())
                        .addValue("tags", String.join(",", p.tags()))
                        .addValue("description", p.description())
                        .addValue("applyUrl", p.applyUrl())
                        .addValue("publishedAt", p.publishedAt() == null ? null : Timestamp.from(p.publishedAt()))
                        .addValue("syncedAt", syncedTs)
                        .addValue("embedding", formatRealArray(p.embedding()), Types.VARCHAR)
                        .addValue("embeddingModel", formatRealArray(p.embedding()) == null ? null : p.embeddingModel(),
                                Types.VARCHAR))
                .toArray(MapSqlParameterSource[]::new);
        return jdbc.batchUpdate(sql, batch).length;
    }

    public int deleteStale(Instant olderThan) {
        return jdbc.update("DELETE FROM cv_job_postings WHERE synced_at < :cutoff",
                new MapSqlParameterSource("cutoff", Timestamp.from(olderThan)));
    }

    public List<JobPosting> findFreshByRoleKey(String roleKey, Instant minSyncedAt, int limit) {
        String sql = """
                SELECT source, external_id, title, company, location, salary, work_mode,
                       tags, description, apply_url, published_at, embedding, embedding_model
                FROM cv_job_postings
                WHERE role_key = :roleKey AND synced_at >= :minSyncedAt
                ORDER BY COALESCE(published_at, synced_at) DESC
                LIMIT :limit
                """;
        return jdbc.query(sql,
                new MapSqlParameterSource("roleKey", roleKey)
                        .addValue("minSyncedAt", Timestamp.from(minSyncedAt))
                        .addValue("limit", limit),
                CvJobPostingRepository::mapRow);
    }

    public List<JobPosting> findAllFresh(Instant minSyncedAt, int limit) {
        String sql = """
                SELECT source, external_id, title, company, location, salary, work_mode,
                       tags, description, apply_url, published_at, embedding, embedding_model
                FROM cv_job_postings
                WHERE synced_at >= :minSyncedAt
                ORDER BY COALESCE(published_at, synced_at) DESC
                LIMIT :limit
                """;
        return jdbc.query(sql,
                new MapSqlParameterSource("minSyncedAt", Timestamp.from(minSyncedAt))
                        .addValue("limit", limit),
                CvJobPostingRepository::mapRow);
    }

    public Optional<Instant> lastSyncedAtForRole(String roleKey) {
        List<Timestamp> rows = jdbc.query(
                "SELECT MAX(synced_at) FROM cv_job_postings WHERE role_key = :roleKey",
                new MapSqlParameterSource("roleKey", roleKey),
                (rs, rowNum) -> rs.getTimestamp(1));
        if (rows.isEmpty() || rows.getFirst() == null) {
            return Optional.empty();
        }
        return Optional.of(rows.getFirst().toInstant());
    }

    public Optional<Instant> lastSyncedAtAny() {
        List<Timestamp> rows = jdbc.query(
                "SELECT MAX(synced_at) FROM cv_job_postings",
                new MapSqlParameterSource(),
                (rs, rowNum) -> rs.getTimestamp(1));
        if (rows.isEmpty() || rows.getFirst() == null) {
            return Optional.empty();
        }
        return Optional.of(rows.getFirst().toInstant());
    }

    public List<String> findDistinctRoleKeys(int limit) {
        return jdbc.query(
                "SELECT role_key FROM cv_job_postings WHERE role_key <> '' "
                        + "GROUP BY role_key ORDER BY MAX(synced_at) DESC LIMIT :limit",
                new MapSqlParameterSource("limit", limit),
                (rs, rowNum) -> rs.getString(1));
    }

    /** A stored posting that needs a new vector, with the row id {@link #updateEmbedding} takes. */
    public record StalePosting(java.util.UUID id, JobPosting posting) {
    }

    /** Rows with no vector or a vector of another (or no) model, oldest sync first, at most {@code limit}. */
    public List<StalePosting> findStale(String model, int limit) {
        String sql = """
                SELECT id, source, external_id, title, company, location, salary, work_mode,
                       tags, description, apply_url, published_at, embedding, embedding_model
                FROM cv_job_postings
                WHERE embedding IS NULL OR embedding_model IS DISTINCT FROM :model
                ORDER BY synced_at ASC
                LIMIT :limit
                """;
        return jdbc.query(sql, new MapSqlParameterSource("model", model).addValue("limit", limit),
                (rs, rowNum) -> new StalePosting(rs.getObject("id", java.util.UUID.class), mapRow(rs, rowNum)));
    }

    /** How many stored postings carry a vector of {@code model}; it changes when a sync embeds or prunes. */
    public long countEmbedded(String model) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM cv_job_postings WHERE embedding IS NOT NULL AND embedding_model = :model",
                new MapSqlParameterSource("model", model), Long.class);
        return count == null ? 0 : count;
    }

    /** Writes the vector and its model together; nothing when the vector is empty. */
    public int updateEmbedding(java.util.UUID id, float[] vector, String model) {
        String formatted = formatRealArray(vector);
        if (formatted == null) {
            return 0;
        }
        return jdbc.update("UPDATE cv_job_postings SET embedding = CAST(:embedding AS real[]), "
                + "embedding_model = :model WHERE id = :id",
                new MapSqlParameterSource("id", id)
                        .addValue("embedding", formatted, Types.VARCHAR)
                        .addValue("model", model));
    }

    static String formatRealArray(float[] vector) {
        if (vector == null || vector.length == 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder(vector.length * 10 + 2);
        sb.append('{');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            float v = Float.isFinite(vector[i]) ? vector[i] : 0.0f;
            sb.append(v);
        }
        sb.append('}');
        return sb.toString();
    }

    private static float[] readEmbedding(ResultSet rs) throws SQLException {
        Array sqlArray = rs.getArray("embedding");
        if (sqlArray == null) {
            return null;
        }
        try {
            Object raw = sqlArray.getArray();
            if (raw instanceof Float[] boxed) {
                float[] out = new float[boxed.length];
                for (int i = 0; i < boxed.length; i++) {
                    out[i] = boxed[i] == null ? 0.0f : boxed[i];
                }
                return out;
            }
            if (raw instanceof Number[] nums) {
                float[] out = new float[nums.length];
                for (int i = 0; i < nums.length; i++) {
                    out[i] = nums[i] == null ? 0.0f : nums[i].floatValue();
                }
                return out;
            }
            return null;
        } finally {
            sqlArray.free();
        }
    }

    private static JobPosting mapRow(ResultSet rs, int rowNum) throws SQLException {
        String rawTags = rs.getString("tags");
        List<String> tags = (rawTags == null || rawTags.isBlank()) ? List.of()
                : Arrays.stream(rawTags.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        Timestamp pub = rs.getTimestamp("published_at");
        return new JobPosting(
                rs.getString("source"),
                rs.getString("external_id"),
                rs.getString("title"),
                rs.getString("company"),
                rs.getString("location"),
                rs.getString("salary"),
                rs.getString("work_mode"),
                tags,
                rs.getString("description"),
                rs.getString("apply_url"),
                pub == null ? null : pub.toInstant(),
                readEmbedding(rs),
                rs.getString("embedding_model"));
    }
}
