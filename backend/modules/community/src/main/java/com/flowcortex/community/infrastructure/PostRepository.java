package com.flowcortex.community.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Posts with their images, likes and saves. Every read returns only posts that are not hidden by moderation and whose
 * author the viewer may see, or is; the viewer is always a signed-in member.
 */
@Repository
public class PostRepository {

    /**
     * A post as one viewer sees it.
     *
     * @param replies  only those the viewer can list
     * @param position the time its list is ordered by: when it was saved in the saved list, else when it was posted
     * @param rank     likes counted for the popular order; 0 in every other list
     */
    public record Post(UUID id, UUID authorId, String username, String name, String body, UUID workflowId,
            Instant createdAt, Instant editedAt, long likes, long replies, boolean liked, boolean saved,
            Instant position, long rank) {
    }

    /** One stored image; {@code postId} is the post it belongs to. */
    public record PostImage(UUID id, UUID postId, String objectKey, String mimeType, int width, int height) {
    }

    /** Where a reading of the popular order stopped. */
    public record PopularPosition(long likes, Instant at, UUID id) {
    }

    private static final String SHOWN = "p.status = 'visible' AND " + MemberVisibility.authorVisible("p.author_id");
    private static final String AUTHOR = MemberVisibility.joinAuthor("p.author_id");
    private static final String VIEWER = "CAST(:viewer AS uuid)";
    private static final String COLUMNS = "p.id, p.author_id, a.username, a.name, p.body, p.workflow_id, p.created_at,"
            + " p.edited_at, (SELECT count(*) FROM community_post_like l WHERE l.post_id = p.id) AS likes,"
            + " (SELECT count(*) FROM " + ReplyRepository.SHOWN_ON_POST + ") AS replies,"
            + " EXISTS (SELECT 1 FROM community_post_like l WHERE l.post_id = p.id AND l.user_id = " + VIEWER
            + ") AS liked, EXISTS (SELECT 1 FROM community_post_save v WHERE v.post_id = p.id AND v.user_id = "
            + VIEWER + ") AS saved";

    private final NamedParameterJdbcTemplate jdbc;

    PostRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty for every reason a post is not shown; the caller cannot tell which. */
    public Optional<Post> find(UUID id, UUID viewer) {
        return jdbc.query("SELECT " + COLUMNS + ", p.created_at AS position, 0 AS rank FROM community_post p" + AUTHOR
                + "WHERE p.id = :id AND " + SHOWN, MemberVisibility.params(viewer).addValue("id", id),
                PostRepository::post).stream().findFirst();
    }

    /** Newest first, after the position given; null reads from the top. */
    public List<Post> newest(UUID viewer, boolean followedOnly, Instant beforeAt, UUID beforeId, int limit) {
        MapSqlParameterSource params = MemberVisibility.params(viewer).addValue("limit", limit);
        String followed = followedOnly ? " AND " + MemberRepository.PRESSED_FOLLOW : "";
        return jdbc.query("SELECT " + COLUMNS + ", p.created_at AS position, 0 AS rank FROM community_post p" + AUTHOR
                + "WHERE " + SHOWN + followed + before("p.created_at", beforeAt, beforeId, params)
                + " ORDER BY p.created_at DESC, p.id DESC LIMIT :limit", params, PostRepository::post);
    }

    /** What the viewer saved, last saved first. */
    public List<Post> saved(UUID viewer, Instant beforeAt, UUID beforeId, int limit) {
        MapSqlParameterSource params = MemberVisibility.params(viewer).addValue("limit", limit);
        return jdbc.query("SELECT " + COLUMNS + ", s.created_at AS position, 0 AS rank FROM community_post_save s"
                + " JOIN community_post p ON p.id = s.post_id" + AUTHOR + "WHERE s.user_id = " + VIEWER + " AND "
                + SHOWN + before("s.created_at", beforeAt, beforeId, params)
                + " ORDER BY s.created_at DESC, p.id DESC LIMIT :limit", params, PostRepository::post);
    }

    /** Most liked first among the posts from {@code since} to {@code asOf}, counting the likes up to {@code asOf}. */
    // shortcut: counts the likes of every post in the window, store the count on the post past ~50k posts a month
    public List<Post> popular(UUID viewer, Instant since, Instant asOf, PopularPosition after, int limit) {
        MapSqlParameterSource params = MemberVisibility.params(viewer).addValue("limit", limit)
                .addValue("since", Timestamp.from(since)).addValue("asOf", Timestamp.from(asOf));
        String next = "";
        if (after != null) {
            next = " WHERE (r.rank, r.created_at, r.id) < (:likes, :beforeAt, :beforeId)";
            params.addValue("likes", after.likes()).addValue("beforeAt", Timestamp.from(after.at()))
                    .addValue("beforeId", after.id());
        }
        String ranked = "SELECT p.id, p.created_at, (SELECT count(*) FROM community_post_like l WHERE l.post_id = p.id"
                + " AND l.created_at <= :asOf) AS rank FROM community_post p" + AUTHOR + "WHERE " + SHOWN
                + " AND p.created_at > :since AND p.created_at <= :asOf";
        return jdbc.query("SELECT " + COLUMNS + ", p.created_at AS position, k.rank FROM (SELECT * FROM (" + ranked
                + ") r" + next + " ORDER BY r.rank DESC, r.created_at DESC, r.id DESC LIMIT :limit) k"
                + " JOIN community_post p ON p.id = k.id" + AUTHOR
                + "ORDER BY k.rank DESC, p.created_at DESC, p.id DESC", params, PostRepository::post);
    }

    public void insert(UUID id, UUID authorId, String body, UUID workflowId, Instant now) {
        jdbc.update("INSERT INTO community_post (id, author_id, body, workflow_id, created_at)"
                + " VALUES (:id, :author, :body, :workflow, :now)", new MapSqlParameterSource("id", id)
                .addValue("author", authorId).addValue("body", body).addValue("workflow", workflowId)
                .addValue("now", Timestamp.from(now)));
    }

    /** The images keep the order given. */
    public void insertImages(List<PostImage> images) {
        for (int position = 0; position < images.size(); position++) {
            PostImage image = images.get(position);
            jdbc.update("INSERT INTO community_post_image (id, post_id, position, object_key, mime_type, width, height)"
                    + " VALUES (:id, :post, :position, :key, :mime, :width, :height)",
                    new MapSqlParameterSource("id", image.id()).addValue("post", image.postId())
                            .addValue("position", position).addValue("key", image.objectKey())
                            .addValue("mime", image.mimeType()).addValue("width", image.width())
                            .addValue("height", image.height()));
        }
    }

    /** The images of each post, in order; a post without any is absent. */
    public Map<UUID, List<PostImage>> images(Collection<UUID> postIds) {
        if (postIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.query("SELECT id, post_id, object_key, mime_type, width, height FROM community_post_image"
                + " WHERE post_id IN (:posts) ORDER BY post_id, position", new MapSqlParameterSource("posts", postIds),
                (rs, row) -> new PostImage(rs.getObject("id", UUID.class), rs.getObject("post_id", UUID.class),
                        rs.getString("object_key"), rs.getString("mime_type"), rs.getInt("width"),
                        rs.getInt("height"))).stream().collect(Collectors.groupingBy(PostImage::postId));
    }

    /** @return false when the post is unknown, hidden or another member's */
    public boolean updateBody(UUID id, UUID authorId, String body, Instant now) {
        return jdbc.update("UPDATE community_post SET body = :body, edited_at = :now"
                + " WHERE id = :id AND author_id = :author AND status = 'visible'",
                new MapSqlParameterSource("id", id).addValue("author", authorId).addValue("body", body)
                        .addValue("now", Timestamp.from(now))) == 1;
    }

    /** @return false when the post is unknown or another member's */
    public boolean delete(UUID id, UUID authorId) {
        return jdbc.update("DELETE FROM community_post WHERE id = :id AND author_id = :author",
                new MapSqlParameterSource("id", id).addValue("author", authorId)) == 1;
    }

    /** @return false when the member already liked it, or the post was deleted or hidden meanwhile */
    public boolean like(UUID postId, UUID userId, Instant now) {
        return mark("community_post_like", postId, userId, now);
    }

    public void unlike(UUID postId, UUID userId) {
        unmark("community_post_like", postId, userId);
    }

    public void save(UUID postId, UUID userId, Instant now) {
        mark("community_post_save", postId, userId, now);
    }

    public void unsave(UUID postId, UUID userId) {
        unmark("community_post_save", postId, userId);
    }

    /** @return false when this member's like was already announced to the author that day */
    public boolean claimLikeNotice(UUID postId, UUID likerId, LocalDate day) {
        return jdbc.update("INSERT INTO community_like_notice (post_id, liker_id, day) VALUES (:post, :user, :day)"
                + " ON CONFLICT (post_id, liker_id) DO UPDATE SET day = EXCLUDED.day"
                + " WHERE community_like_notice.day <> EXCLUDED.day",
                pair(postId, likerId).addValue("day", day)) == 1;
    }

    public int likeNoticesOn(UUID postId, LocalDate day) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM community_like_notice WHERE post_id = :post"
                + " AND day = :day", new MapSqlParameterSource("post", postId).addValue("day", day), Integer.class);
        return count == null ? 0 : count;
    }

    /** The row lock makes a concurrent delete of the post wait, or leaves nothing to insert after it. */
    private boolean mark(String table, UUID postId, UUID userId, Instant now) {
        return jdbc.update("INSERT INTO " + table + " (post_id, user_id, created_at)"
                + " (SELECT p.id, :user, :now FROM community_post p WHERE p.id = :post AND p.status = 'visible'"
                + " FOR KEY SHARE) ON CONFLICT (post_id, user_id) DO NOTHING",
                pair(postId, userId).addValue("now", Timestamp.from(now))) == 1;
    }

    private void unmark(String table, UUID postId, UUID userId) {
        jdbc.update("DELETE FROM " + table + " WHERE post_id = :post AND user_id = :user", pair(postId, userId));
    }

    private static MapSqlParameterSource pair(UUID postId, UUID userId) {
        return new MapSqlParameterSource("post", postId).addValue("user", userId);
    }

    private static String before(String time, Instant beforeAt, UUID beforeId, MapSqlParameterSource params) {
        if (beforeAt == null) {
            return "";
        }
        params.addValue("beforeAt", Timestamp.from(beforeAt)).addValue("beforeId", beforeId);
        return " AND (" + time + ", p.id) < (:beforeAt, :beforeId)";
    }

    private static Post post(ResultSet rs, int row) throws SQLException {
        Timestamp edited = rs.getTimestamp("edited_at");
        return new Post(rs.getObject("id", UUID.class), rs.getObject("author_id", UUID.class),
                rs.getString("username"), rs.getString("name"), rs.getString("body"),
                rs.getObject("workflow_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                edited == null ? null : edited.toInstant(), rs.getLong("likes"), rs.getLong("replies"),
                rs.getBoolean("liked"), rs.getBoolean("saved"), rs.getTimestamp("position").toInstant(),
                rs.getLong("rank"));
    }
}
