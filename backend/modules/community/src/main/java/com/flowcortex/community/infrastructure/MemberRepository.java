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

/** Reads of members as one viewer sees them. A null viewer is a visitor who has not signed in. */
@Repository
public class MemberRepository {

    /** Which end of a follow a list shows. */
    public enum Side {
        FOLLOWERS("f.follower_id", "f.member_id"),
        FOLLOWING("f.member_id", "f.follower_id");

        private final String listed;
        private final String subject;

        Side(String listed, String subject) {
            this.listed = listed;
            this.subject = subject;
        }
    }

    /**
     * A profile the viewer may see.
     *
     * @param following    the viewer pressed follow, whatever that opens now
     * @param liveFollower the viewer's follow opens what this member shares with followers
     */
    public record Member(UUID userId, String username, String name, Instant joinedAt, String bio,
            String activityPrivacy, String statsPrivacy, boolean following, boolean liveFollower,
            boolean followsViewer) {
    }

    /** One line of a follower or following list; {@code open} says the viewer may open that member's profile. */
    public record ListedMember(UUID followId, Instant followedAt, UUID userId, String username, String name,
            boolean open, boolean following) {
    }

    /** A member a block may name. */
    public record Target(UUID userId, String username, String name) {
    }

    static final String PRESSED_FOLLOW = "EXISTS (SELECT 1 FROM community_follow pf"
            + " WHERE pf.follower_id = CAST(:viewer AS uuid) AND pf.member_id = m.user_id)";

    private final NamedParameterJdbcTemplate jdbc;

    MemberRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Empty for every reason a profile is not shown; the caller cannot tell which. */
    public Optional<Member> findVisible(String username, UUID viewer) {
        return jdbc.query("SELECT m.*, " + PRESSED_FOLLOW + " AS following, " + MemberVisibility.FOLLOWED_BY_VIEWER
                + " AS live_follower, " + MemberVisibility.FOLLOWS_VIEWER + " AS follows_viewer"
                + " FROM community_member m WHERE m.username = :username AND " + MemberVisibility.VISIBLE,
                MemberVisibility.params(viewer).addValue("username", username), MemberRepository::member)
                .stream().findFirst();
    }

    /** A member the viewer can see, or one who follows the viewer and so appears in the viewer's own list. */
    public Optional<Target> findBlockable(String username, UUID viewer) {
        return jdbc.query("SELECT m.user_id, m.username, m.name FROM community_member m WHERE m.username = :username"
                + " AND (" + MemberVisibility.VISIBLE + " OR " + MemberVisibility.FOLLOWS_VIEWER + ")",
                MemberVisibility.params(viewer).addValue("username", username),
                (rs, row) -> new Target(rs.getObject("user_id", UUID.class), rs.getString("username"),
                        rs.getString("name"))).stream().findFirst();
    }

    /** The name others see for a member whose page is on; the account's own name may hold part of an email. */
    public Optional<String> displayName(UUID member) {
        return jdbc.queryForList("SELECT name FROM community_member WHERE user_id = :member",
                new MapSqlParameterSource("member", member), String.class).stream().findFirst();
    }

    /** The name {@code viewer} sees on that member's page; empty when the page is not shown to them. */
    public Optional<String> nameShownTo(UUID viewer, UUID member) {
        return jdbc.queryForList("SELECT m.name FROM community_member m WHERE m.user_id = :member AND "
                + MemberVisibility.VISIBLE, MemberVisibility.params(viewer).addValue("member", member), String.class)
                .stream().findFirst();
    }

    /** Whether others can see who this member is, which following, posting, replying and liking require. */
    public boolean isListed(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM community_member"
                + " WHERE user_id = :user AND profile_privacy <> 'only_me')",
                new MapSqlParameterSource("user", userId), Boolean.class));
    }

    /** Up to {@code limit} members, newest follow first, after the position given; null reads from the top. */
    public List<ListedMember> list(Side side, UUID subject, UUID viewer, Instant beforeAt, UUID beforeId, int limit) {
        MapSqlParameterSource params = MemberVisibility.params(viewer).addValue("subject", subject)
                .addValue("limit", limit);
        String after = "";
        if (beforeAt != null) {
            after = " AND (f.created_at, f.id) < (:beforeAt, :beforeId)";
            params.addValue("beforeAt", Timestamp.from(beforeAt)).addValue("beforeId", beforeId);
        }
        return jdbc.query("SELECT f.id AS follow_id, f.created_at AS followed_at, m.user_id, m.username, m.name, "
                + MemberVisibility.VISIBLE + " AS open, " + PRESSED_FOLLOW + " AS following" + listed(side) + after
                + " ORDER BY f.created_at DESC, f.id DESC LIMIT :limit", params,
                (rs, row) -> new ListedMember(rs.getObject("follow_id", UUID.class),
                        rs.getTimestamp("followed_at").toInstant(), rs.getObject("user_id", UUID.class),
                        rs.getString("username"), rs.getString("name"), rs.getBoolean("open"),
                        rs.getBoolean("following")));
    }

    public long count(Side side, UUID subject, UUID viewer) {
        Long count = jdbc.queryForObject("SELECT count(*)" + listed(side),
                MemberVisibility.params(viewer).addValue("subject", subject), Long.class);
        return count == null ? 0 : count;
    }

    /** A member sees everyone on their own lists: whoever follows someone lets that person see who they are. */
    private static String listed(Side side) {
        return " FROM community_follow f JOIN community_member m ON m.user_id = " + side.listed
                + " WHERE " + side.subject + " = :subject AND m.profile_privacy <> 'only_me'"
                + " AND (:subject = CAST(:viewer AS uuid) OR " + MemberVisibility.VISIBLE + ")";
    }

    private static Member member(ResultSet rs, int row) throws SQLException {
        return new Member(rs.getObject("user_id", UUID.class), rs.getString("username"), rs.getString("name"),
                rs.getTimestamp("joined_at").toInstant(), rs.getString("bio"), rs.getString("activity_privacy"),
                rs.getString("stats_privacy"), rs.getBoolean("following"), rs.getBoolean("live_follower"),
                rs.getBoolean("follows_viewer"));
    }
}
