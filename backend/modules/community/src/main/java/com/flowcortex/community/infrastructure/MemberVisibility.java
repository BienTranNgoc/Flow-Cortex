package com.flowcortex.community.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;

/**
 * The one rule of who sees whom, as SQL over a {@code community_member} row aliased {@code m} and the parameter
 * {@code :viewer} (null for a visitor). Lists and counts use the same text, so a count never tells of a member the
 * list hides.
 */
final class MemberVisibility {

    private static final String VIEWER = "CAST(:viewer AS uuid)";

    /** A block in either direction between the viewer and {@code m}. */
    private static final String BLOCKED = "EXISTS (SELECT 1 FROM community_block b"
            + " WHERE (b.blocker_id = " + VIEWER + " AND b.blocked_id = m.user_id)"
            + " OR (b.blocker_id = m.user_id AND b.blocked_id = " + VIEWER + "))";

    /**
     * The viewer follows {@code m}. A follow opens nothing while the follower's own profile is off or shown to
     * nobody: {@code m} could not see who is reading.
     */
    static final String FOLLOWED_BY_VIEWER = "EXISTS (SELECT 1 FROM community_follow vf"
            + " JOIN community_member v ON v.user_id = vf.follower_id AND v.profile_privacy <> 'only_me'"
            + " WHERE vf.follower_id = " + VIEWER + " AND vf.member_id = m.user_id)";

    /** {@code m} follows the viewer. */
    static final String FOLLOWS_VIEWER = "(m.profile_privacy <> 'only_me' AND EXISTS (SELECT 1 FROM community_follow mf"
            + " WHERE mf.follower_id = m.user_id AND mf.member_id = " + VIEWER + "))";

    static final String VISIBLE = "(m.user_id = " + VIEWER + " OR (NOT " + BLOCKED + " AND ("
            + "(m.profile_privacy = 'everyone' AND (" + VIEWER + " IS NOT NULL OR m.open_to_visitors))"
            + " OR (m.profile_privacy = 'followers' AND " + FOLLOWED_BY_VIEWER + "))))";

    private MemberVisibility() {
    }

    /** The writer {@code id} names, as {@code a}, with their {@code m} row while they have a page. */
    static String joinAuthor(String id) {
        return " JOIN community_account a ON a.user_id = " + id + " LEFT JOIN community_member m ON m.user_id = " + id
                + " ";
    }

    /** What writers may read after {@link #joinAuthor}: their own words always, even with their page off. */
    static String authorVisible(String id) {
        return "(" + id + " = " + VIEWER + " OR " + VISIBLE + ")";
    }

    static MapSqlParameterSource params(UUID viewer) {
        return new MapSqlParameterSource("viewer", viewer == null ? null : viewer.toString());
    }
}
