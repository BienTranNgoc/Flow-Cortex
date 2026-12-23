package com.flowcortex.community.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Replies to posts, one level deep. A reply whose author the viewer may not see is neither listed nor counted. */
@Repository
public class ReplyRepository {

    public record Reply(UUID id, UUID authorId, String username, String name, String body, Instant createdAt) {
    }

    /** The replies the viewer can list on the post aliased {@code p}; the count of a post reads the same text. */
    static final String SHOWN_ON_POST = "community_reply r" + MemberVisibility.joinAuthor("r.author_id")
            + "WHERE r.post_id = p.id AND r.status = 'visible' AND " + MemberVisibility.authorVisible("r.author_id");

    private static final String SELECT = "SELECT r.id, r.author_id, a.username, a.name, r.body, r.created_at"
            + " FROM (SELECT CAST(:post AS uuid) AS id) p, " + SHOWN_ON_POST;

    private final NamedParameterJdbcTemplate jdbc;

    ReplyRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Oldest first, after the position given; null reads from the start. */
    public List<Reply> list(UUID postId, UUID viewer, Instant afterAt, UUID afterId, int limit) {
        MapSqlParameterSource params = MemberVisibility.params(viewer).addValue("post", postId)
                .addValue("limit", limit);
        String after = "";
        if (afterAt != null) {
            after = " AND (r.created_at, r.id) > (:afterAt, :afterId)";
            params.addValue("afterAt", Timestamp.from(afterAt)).addValue("afterId", afterId);
        }
        return jdbc.query(SELECT + after + " ORDER BY r.created_at, r.id LIMIT :limit", params, ReplyRepository::reply);
    }

    /** Empty for every reason a reply is not listed under the post; the caller cannot tell which. */
    public Optional<Reply> find(UUID id, UUID postId, UUID viewer) {
        return jdbc.query(SELECT + " AND r.id = :id", MemberVisibility.params(viewer).addValue("post", postId)
                .addValue("id", id), ReplyRepository::reply).stream().findFirst();
    }

    /** @return false when the post was deleted or hidden meanwhile */
    public boolean insert(UUID id, UUID postId, UUID authorId, String body, Instant now) {
        return jdbc.update("INSERT INTO community_reply (id, post_id, author_id, body, created_at)"
                + " SELECT :id, p.id, :author, :body, :now FROM community_post p"
                + " WHERE p.id = :post AND p.status = 'visible' FOR KEY SHARE",
                new MapSqlParameterSource("id", id).addValue("post", postId).addValue("author", authorId)
                        .addValue("body", body).addValue("now", Timestamp.from(now))) == 1;
    }

    /** @return false when the reply is unknown, on another post or another member's */
    public boolean delete(UUID id, UUID postId, UUID authorId) {
        return jdbc.update("DELETE FROM community_reply WHERE id = :id AND post_id = :post AND author_id = :author",
                new MapSqlParameterSource("id", id).addValue("post", postId).addValue("author", authorId)) == 1;
    }

    private static Reply reply(ResultSet rs, int row) throws SQLException {
        return new Reply(rs.getObject("id", UUID.class), rs.getObject("author_id", UUID.class),
                rs.getString("username"), rs.getString("name"), rs.getString("body"),
                rs.getTimestamp("created_at").toInstant());
    }
}
