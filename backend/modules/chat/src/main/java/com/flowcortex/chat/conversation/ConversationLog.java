package com.flowcortex.chat.conversation;

import com.flowcortex.chat.conversation.ConversationStore.Feedback;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

/**
 * Reads any member's conversation for the admin log. Unlike {@link ConversationStore} nothing here is scoped by
 * the owner, so the caller checks the permission and records the read before it asks for a {@link #thread}. The
 * listing carries no title: a title is made from the member's own words.
 */
@Component("chatConversationLog")
public class ConversationLog {

    private static final String LISTED = "SELECT c.id, c.owner_id, c.created_at, c.last_activity_at, "
            + "(SELECT count(*) FROM chat_message m WHERE m.conversation_id = c.id) AS messages "
            + "FROM chat_conversation c ";

    private static final RowMapper<LoggedConversation> CONVERSATION = (rs, rowNum) -> new LoggedConversation(
            rs.getObject("id", UUID.class), rs.getObject("owner_id", UUID.class),
            rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("last_activity_at").toInstant(),
            rs.getInt("messages"));

    private static final RowMapper<LoggedMessage> MESSAGE = (rs, rowNum) -> new LoggedMessage(
            rs.getObject("id", UUID.class), rs.getInt("seq"), rs.getString("role"), rs.getString("kind"),
            rs.getString("body"), rs.getString("payload"), rs.getString("status"),
            rs.getTimestamp("created_at").toInstant(), rs.getBoolean("superseded"),
            rs.getString("verdict") == null ? null : new Feedback(rs.getString("verdict"), rs.getString("reason")));

    private final JdbcTemplate jdbcTemplate;

    ConversationLog(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record LoggedConversation(UUID id, UUID ownerId, Instant createdAt, Instant lastActivityAt,
            int messages) {
    }

    /** {@code superseded} is true for a message an edit replaced; {@code feedback} is null without a rating. */
    public record LoggedMessage(UUID id, int seq, String role, String kind, String body, String payload,
            String status, Instant createdAt, boolean superseded, Feedback feedback) {
    }

    public record Thread(String title, List<LoggedMessage> messages) {
    }

    /** The conversation with this id, or every conversation of the member with this id, latest activity first. */
    public List<LoggedConversation> find(UUID conversationOrMember, int limit, long offset) {
        return jdbcTemplate.query(LISTED + "WHERE c.id = ? OR c.owner_id = ? "
                        + "ORDER BY c.last_activity_at DESC, c.id DESC LIMIT ? OFFSET ?",
                CONVERSATION, conversationOrMember, conversationOrMember, limit, offset);
    }

    public long count(UUID conversationOrMember) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM chat_conversation WHERE id = ? OR owner_id = ?",
                Long.class, conversationOrMember, conversationOrMember);
    }

    public Optional<LoggedConversation> conversation(UUID id) {
        return jdbcTemplate.query(LISTED + "WHERE c.id = ?", CONVERSATION, id).stream().findFirst();
    }

    /** Every message in order, the replaced ones included; empty when the conversation is gone. */
    public Optional<Thread> thread(UUID id) {
        return jdbcTemplate.queryForList("SELECT title FROM chat_conversation WHERE id = ?", String.class, id)
                .stream().findFirst()
                .map(title -> new Thread(title, jdbcTemplate.query("SELECT m.id, m.seq, m.role, m.kind, m.body, "
                        + "m.payload::text AS payload, m.status, m.created_at, "
                        + "m.superseded_at IS NOT NULL AS superseded, f.verdict, f.reason FROM chat_message m "
                        + "JOIN chat_conversation c ON c.id = m.conversation_id "
                        + "LEFT JOIN chat_message_feedback f ON f.message_id = m.id AND f.member_id = c.owner_id "
                        + "WHERE m.conversation_id = ? ORDER BY m.seq", MESSAGE, id)));
    }
}
