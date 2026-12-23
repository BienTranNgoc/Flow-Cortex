package com.flowcortex.chat.conversation;

import com.flowcortex.chat.web.ChatProblemException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A member's rating of the finished answers in their own conversations, one per member and message. */
@Component("chatFeedbackStore")
public class FeedbackStore {

    private final JdbcTemplate jdbcTemplate;

    FeedbackStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Stores the rating, replacing the member's earlier one; {@code reason} is null for none.
     *
     * @throws ChatProblemException 404 for a conversation or message that is not the member's, 409
     *         {@code chat-message-not-rateable} for anything but a finished answer still in the thread
     */
    @Transactional
    public void rate(UUID ownerId, UUID conversationId, UUID messageId, String verdict, String reason) {
        int stored = jdbcTemplate.update("INSERT INTO chat_message_feedback (message_id, member_id, verdict, reason) "
                + "SELECT m.id, c.owner_id, ?, ? FROM chat_message m "
                + "JOIN chat_conversation c ON c.id = m.conversation_id "
                + "WHERE m.id = ? AND c.id = ? AND c.owner_id = ? AND m.role = 'assistant' AND m.kind = 'text' "
                + "AND m.status IN ('done', 'stopped') AND m.superseded_at IS NULL "
                + "ON CONFLICT (message_id, member_id) DO UPDATE SET verdict = EXCLUDED.verdict, "
                + "reason = EXCLUDED.reason, updated_at = now()",
                verdict, reason, messageId, conversationId, ownerId);
        if (stored == 0) {
            requireMessage(ownerId, conversationId, messageId);
            throw ChatProblemException.messageNotRateable();
        }
    }

    /**
     * Removes the member's rating; a message without one is left as it is.
     *
     * @throws ChatProblemException 404 for a conversation or message that is not the member's
     */
    @Transactional
    public void clear(UUID ownerId, UUID conversationId, UUID messageId) {
        requireMessage(ownerId, conversationId, messageId);
        jdbcTemplate.update("DELETE FROM chat_message_feedback WHERE message_id = ? AND member_id = ?", messageId,
                ownerId);
    }

    private void requireMessage(UUID ownerId, UUID conversationId, UUID messageId) {
        if (!exists("SELECT EXISTS (SELECT 1 FROM chat_conversation WHERE id = ? AND owner_id = ?)", conversationId,
                ownerId)) {
            throw ChatProblemException.conversationNotFound();
        }
        if (!exists("SELECT EXISTS (SELECT 1 FROM chat_message WHERE id = ? AND conversation_id = ?)", messageId,
                conversationId)) {
            throw ChatProblemException.messageNotFound();
        }
    }

    private boolean exists(String sql, UUID first, UUID second) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(sql, Boolean.class, first, second));
    }
}
