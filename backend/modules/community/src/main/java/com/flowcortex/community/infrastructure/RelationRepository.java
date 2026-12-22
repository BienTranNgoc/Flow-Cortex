package com.flowcortex.community.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Follows, blocks and follow notices. A writer of one pair first takes {@link #lockPair} in its transaction. */
@Repository
public class RelationRepository {

    /** A block as its maker sees it; the names are the ones at the time of the block. */
    public record Block(UUID id, String username, String name, Instant createdAt) {
    }

    private static final String BLOCK_COLUMNS = "id, username, name, created_at";

    private final NamedParameterJdbcTemplate jdbc;

    RelationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Serialises follow and block of two members, whoever starts, until the surrounding transaction ends. */
    public void lockPair(UUID one, UUID other) {
        boolean ordered = one.compareTo(other) < 0;
        lock("community-pair:" + (ordered ? one : other) + ":" + (ordered ? other : one));
    }

    /** Serialises the day's follow notices of one member, so each one counts the ones before it. */
    public void lockNotices(UUID memberId) {
        lock("community-notice:" + memberId);
    }

    private void lock(String key) {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))",
                new MapSqlParameterSource("key", key), Object.class);
    }

    public boolean blockedEitherWay(UUID one, UUID other) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM community_block"
                + " WHERE (blocker_id = :one AND blocked_id = :other) OR (blocker_id = :other AND blocked_id = :one))",
                pair(one, other), Boolean.class));
    }

    /** @return false when the follow already existed */
    public boolean insertFollow(UUID followerId, UUID memberId, Instant now) {
        return jdbc.update("INSERT INTO community_follow (id, follower_id, member_id, created_at)"
                + " VALUES (:id, :one, :other, :now) ON CONFLICT (follower_id, member_id) DO NOTHING",
                pair(followerId, memberId).addValue("id", UUID.randomUUID()).addValue("now", Timestamp.from(now))) == 1;
    }

    /** Removes the caller's own follow of whoever holds the name, also while that member's page is not shown. */
    public void deleteFollow(UUID followerId, String username) {
        jdbc.update("DELETE FROM community_follow f USING community_account a WHERE f.follower_id = :follower"
                + " AND f.member_id = a.user_id AND a.username = :username",
                new MapSqlParameterSource("follower", followerId).addValue("username", username));
    }

    public void deleteFollowsBetween(UUID one, UUID other) {
        jdbc.update("DELETE FROM community_follow WHERE (follower_id = :one AND member_id = :other)"
                + " OR (follower_id = :other AND member_id = :one)", pair(one, other));
    }

    /** Stores the block, or returns the one already there. */
    public Block block(UUID blockerId, UUID blockedId, String username, String name, Instant now) {
        MapSqlParameterSource params = pair(blockerId, blockedId).addValue("id", UUID.randomUUID())
                .addValue("username", username).addValue("name", name).addValue("now", Timestamp.from(now));
        jdbc.update("INSERT INTO community_block (id, blocker_id, blocked_id, username, name, created_at)"
                + " VALUES (:id, :one, :other, :username, :name, :now) ON CONFLICT (blocker_id, blocked_id) DO NOTHING",
                params);
        return jdbc.queryForObject("SELECT " + BLOCK_COLUMNS + " FROM community_block"
                + " WHERE blocker_id = :one AND blocked_id = :other", params, RelationRepository::blockRow);
    }

    /** @return false when the block is unknown or another member's */
    public boolean deleteBlock(UUID blockerId, UUID blockId) {
        return jdbc.update("DELETE FROM community_block WHERE id = :id AND blocker_id = :blocker",
                new MapSqlParameterSource("id", blockId).addValue("blocker", blockerId)) == 1;
    }

    /** Up to {@code limit} blocks the member made, newest first, after the position given. */
    public List<Block> blocks(UUID blockerId, Instant beforeAt, UUID beforeId, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("blocker", blockerId).addValue("limit", limit);
        String after = "";
        if (beforeAt != null) {
            after = " AND (created_at, id) < (:beforeAt, :beforeId)";
            params.addValue("beforeAt", Timestamp.from(beforeAt)).addValue("beforeId", beforeId);
        }
        return jdbc.query("SELECT " + BLOCK_COLUMNS + " FROM community_block WHERE blocker_id = :blocker" + after
                + " ORDER BY created_at DESC, id DESC LIMIT :limit", params, RelationRepository::blockRow);
    }

    /** @return false when this follower was already announced to the member that day */
    public boolean claimNotice(UUID memberId, UUID followerId, LocalDate day) {
        return jdbc.update("INSERT INTO community_follow_notice (member_id, follower_id, day)"
                + " VALUES (:one, :other, :day) ON CONFLICT (member_id, follower_id) DO UPDATE SET day = EXCLUDED.day"
                + " WHERE community_follow_notice.day <> EXCLUDED.day",
                pair(memberId, followerId).addValue("day", day)) == 1;
    }

    public int noticesOn(UUID memberId, LocalDate day) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM community_follow_notice WHERE member_id = :member"
                + " AND day = :day", new MapSqlParameterSource("member", memberId).addValue("day", day), Integer.class);
        return count == null ? 0 : count;
    }

    private static MapSqlParameterSource pair(UUID one, UUID other) {
        return new MapSqlParameterSource("one", one).addValue("other", other);
    }

    private static Block blockRow(ResultSet rs, int row) throws SQLException {
        return new Block(rs.getObject("id", UUID.class), rs.getString("username"), rs.getString("name"),
                rs.getTimestamp("created_at").toInstant());
    }
}
