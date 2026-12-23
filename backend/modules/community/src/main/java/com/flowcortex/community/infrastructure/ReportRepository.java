package com.flowcortex.community.infrastructure;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Reports of posts and replies, and the shown or hidden state staff give that content. */
@Repository
public class ReportRepository {

    /** What was reported, with the table that holds it. */
    public enum Kind {
        POST("community_post", "post_id", "id"),
        REPLY("community_reply", "reply_id", "post_id");

        private final String table;
        private final String reportColumn;
        private final String postColumn;

        Kind(String table, String reportColumn, String postColumn) {
            this.table = table;
            this.reportColumn = reportColumn;
            this.postColumn = postColumn;
        }
    }

    /** One reported post or reply, however many members reported it. */
    public record ReportedContent(Kind kind, UUID id, String username, String name, String body, boolean hidden,
            long openReports, Instant lastReportedAt) {
    }

    /** What one member said about the content. */
    public record ReportLine(UUID contentId, String reason, String details) {
    }

    /** Whose content changed state; {@code postId} is the post itself, or the one the reply is under. */
    public record Changed(UUID authorId, UUID postId) {
    }

    private static final String QUEUE = " FROM (SELECT r.post_id, r.reply_id,"
            + " count(*) FILTER (WHERE r.status = 'open') AS open_reports, max(r.created_at) AS last_reported_at"
            + " FROM community_report r GROUP BY r.post_id, r.reply_id) q"
            + " LEFT JOIN community_post p ON p.id = q.post_id LEFT JOIN community_reply y ON y.id = q.reply_id"
            + " JOIN community_account a ON a.user_id = COALESCE(p.author_id, y.author_id)"
            + " WHERE (q.open_reports > 0) = :open";

    private final NamedParameterJdbcTemplate jdbc;

    ReportRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean exists(Kind kind, UUID contentId, UUID reporterId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM community_report WHERE "
                + kind.reportColumn + " = :content AND reporter_id = :reporter)",
                content(contentId).addValue("reporter", reporterId), Boolean.class));
    }

    /**
     * Stores nothing when this member already reported the content, or it was deleted or hidden meanwhile. The row lock
     * makes a concurrent hide wait, so no open report is left on hidden content.
     */
    public void insert(UUID id, Kind kind, UUID contentId, UUID reporterId, String reason, String details,
            Instant now) {
        jdbc.update("INSERT INTO community_report (id, " + kind.reportColumn
                + ", reporter_id, reason, details, created_at)"
                + " (SELECT :id, c.id, :reporter, :reason, :details, CAST(:now AS timestamptz) FROM " + kind.table
                + " c WHERE c.id = :content AND c.status = 'visible' FOR SHARE) ON CONFLICT DO NOTHING",
                content(contentId).addValue("id", id).addValue("reporter", reporterId).addValue("reason", reason)
                        .addValue("details", details, Types.VARCHAR).addValue("now", Timestamp.from(now)));
    }

    /** Last reported first: content with an open report, or content whose reports are all closed. */
    // shortcut: groups every report for one page, keep the counts on the content past ~100k reports
    public List<ReportedContent> page(boolean open, int limit, long offset) {
        return jdbc.query("SELECT COALESCE(q.post_id, q.reply_id) AS content_id, q.reply_id IS NULL AS is_post,"
                + " a.username, a.name, COALESCE(p.body, y.body) AS body,"
                + " COALESCE(p.status, y.status) = 'hidden' AS hidden, q.open_reports, q.last_reported_at" + QUEUE
                + " ORDER BY last_reported_at DESC, content_id DESC LIMIT :limit OFFSET :offset",
                new MapSqlParameterSource("open", open).addValue("limit", limit).addValue("offset", offset),
                (rs, row) -> new ReportedContent(rs.getBoolean("is_post") ? Kind.POST : Kind.REPLY,
                        rs.getObject("content_id", UUID.class), rs.getString("username"), rs.getString("name"),
                        rs.getString("body"), rs.getBoolean("hidden"), rs.getLong("open_reports"),
                        rs.getTimestamp("last_reported_at").toInstant()));
    }

    public long count(boolean open) {
        Long total = jdbc.queryForObject("SELECT count(*)" + QUEUE, new MapSqlParameterSource("open", open),
                Long.class);
        return total == null ? 0 : total;
    }

    /** The reports of each content, newest first; {@code openOnly} leaves the closed ones out. */
    public List<ReportLine> lines(Collection<UUID> contentIds, boolean openOnly) {
        if (contentIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT COALESCE(post_id, reply_id) AS content_id, reason, details FROM community_report"
                + " WHERE (post_id IN (:contents) OR reply_id IN (:contents))" + (openOnly ? " AND status = 'open'" : "")
                + " ORDER BY created_at DESC, id DESC", new MapSqlParameterSource("contents", contentIds),
                (rs, row) -> new ReportLine(rs.getObject("content_id", UUID.class), rs.getString("reason"),
                        rs.getString("details")));
    }

    public boolean isReported(Kind kind, UUID contentId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM community_report WHERE "
                + kind.reportColumn + " = :content)", content(contentId), Boolean.class));
    }

    /** @return empty when the content already was in that state, or is gone */
    public Optional<Changed> setHidden(Kind kind, UUID contentId, boolean hidden) {
        return jdbc.query("UPDATE " + kind.table + " SET status = :status WHERE id = :content AND status <> :status"
                + " RETURNING author_id, " + kind.postColumn + " AS shown_on",
                content(contentId).addValue("status", hidden ? "hidden" : "visible"),
                (rs, row) -> new Changed(rs.getObject("author_id", UUID.class), rs.getObject("shown_on", UUID.class)))
                .stream().findFirst();
    }

    /** Closes the open reports only; earlier decisions stay as they were. */
    public void close(Kind kind, UUID contentId, String status, UUID staffId, Instant now) {
        jdbc.update("UPDATE community_report SET status = :status, closed_by = :staff, closed_at = :now WHERE "
                + kind.reportColumn + " = :content AND status = 'open'",
                content(contentId).addValue("status", status).addValue("staff", staffId)
                        .addValue("now", Timestamp.from(now)));
    }

    private static MapSqlParameterSource content(UUID contentId) {
        return new MapSqlParameterSource("content", contentId);
    }
}
