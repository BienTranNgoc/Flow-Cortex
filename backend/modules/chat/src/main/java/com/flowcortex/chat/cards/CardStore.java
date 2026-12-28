package com.flowcortex.chat.cards;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The statements behind cards and the run messages beside them. A card's {@code payload.state} moves
 * {@code pending} to {@code images-expired} and back, then once to {@code started}; every change is a
 * conditional update, so concurrent confirms cannot both be the one that starts it. A card an edit replaced is
 * no longer there: it cannot be read and no change reaches it.
 */
@Component("chatCardStore")
public class CardStore {

    static final String PENDING = "pending";
    static final String IMAGES_EXPIRED = "images-expired";
    static final String STARTED = "started";
    /** A script card the member set aside; {@code pending} is the open one. */
    static final String PARKED = "parked";
    static final String REPLACED = "replaced";
    /** A script card whose run is being started: no save, set-aside or new version reaches it. */
    static final String STARTING = "starting";

    private static final String COLUMNS = "id, seq, role, kind, body, payload::text AS payload, status, created_at";

    private static final RowMapper<StoredMessage> MESSAGE = (rs, rowNum) -> new StoredMessage(
            rs.getObject("id", UUID.class), rs.getInt("seq"), rs.getString("role"), rs.getString("kind"),
            rs.getString("body"), rs.getString("payload"), rs.getString("status"),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    CardStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean conversationOwned(UUID ownerId, UUID conversationId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM chat_conversation WHERE id = ? AND owner_id = ?)", Boolean.class,
                conversationId, ownerId));
    }

    /**
     * Locks the conversation until the surrounding transaction ends. An edit locks it before it replaces the
     * messages below, so a transaction that changes a card and then appends must take it first too.
     */
    void lockConversation(UUID conversationId) {
        jdbcTemplate.queryForList("SELECT id FROM chat_conversation WHERE id = ? FOR UPDATE", UUID.class,
                conversationId);
    }

    /** The live card message of a conversation; empty when the id is not one there. */
    public Optional<StoredMessage> card(UUID conversationId, UUID messageId) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM chat_message WHERE id = ? AND conversation_id = ? "
                + "AND kind = 'card' AND superseded_at IS NULL", MESSAGE, messageId, conversationId).stream().findFirst();
    }

    /**
     * Appends a finished assistant message of {@code kind} ({@code card} or {@code run}) under the next free
     * number and stamps the conversation active.
     * @return the stored message; empty when the conversation is not the owner's any more
     */
    @Transactional
    public Optional<StoredMessage> append(UUID ownerId, UUID conversationId, String kind, String payloadJson) {
        Optional<Integer> seq = jdbcTemplate.queryForList("UPDATE chat_conversation SET next_seq = next_seq + 1, "
                + "last_activity_at = now() WHERE id = ? AND owner_id = ? RETURNING next_seq - 1", Integer.class,
                conversationId, ownerId).stream().findFirst();
        if (seq.isEmpty()) {
            return Optional.empty();
        }
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO chat_message (id, conversation_id, seq, role, kind, body, payload, status) "
                + "VALUES (?, ?, ?, 'assistant', ?, NULL, ?::jsonb, 'done')", id, conversationId, seq.get(), kind,
                payloadJson);
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM chat_message WHERE id = ?", MESSAGE, id)
                .stream().findFirst();
    }

    /** The open script card of a conversation. */
    public Optional<StoredMessage> openScript(UUID conversationId) {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM chat_message WHERE conversation_id = ? "
                + "AND kind = 'card' AND superseded_at IS NULL AND payload->>'type' = ? AND payload->>'state' = ? "
                + "ORDER BY seq DESC LIMIT 1", MESSAGE, conversationId, ScriptCard.TYPE, PENDING).stream().findFirst();
    }

    /** The card a new version was written from, as it was then. */
    public record Expected(UUID messageId, int revision) {
    }

    public enum ScriptOutcome {
        STORED,
        /** The card the version was written from was saved, set aside or replaced meanwhile. */
        CHANGED,
        /** The answer that asked for the script is no longer being written, or the member stopped it. */
        ENDED,
        GONE
    }

    /** {@code card} is the stored message when the outcome is {@code STORED}; {@code folded} the cards it replaced. */
    public record ScriptAppend(ScriptOutcome outcome, StoredMessage card, List<UUID> folded) {

        static ScriptAppend refused(ScriptOutcome outcome) {
            return new ScriptAppend(outcome, null, List.of());
        }
    }

    /**
     * Stores a script card and folds the open one, under the conversation lock. Nothing is stored unless the answer
     * {@code answerId} is still streaming without a stop request (its row stays locked until commit) and, with
     * {@code expected}, that card is still open at that revision.
     */
    @Transactional
    public ScriptAppend appendScript(UUID ownerId, UUID conversationId, UUID answerId, String payloadJson,
            Expected expected) {
        lockConversation(conversationId);
        if (!conversationOwned(ownerId, conversationId)) {
            return ScriptAppend.refused(ScriptOutcome.GONE);
        }
        if (jdbcTemplate.queryForList("SELECT id FROM chat_message WHERE id = ? AND conversation_id = ? "
                + "AND status = 'streaming' AND NOT stop_requested FOR UPDATE", UUID.class, answerId, conversationId)
                .isEmpty()) {
            return ScriptAppend.refused(ScriptOutcome.ENDED);
        }
        if (expected != null && jdbcTemplate.queryForList("SELECT id FROM chat_message WHERE id = ? "
                + "AND conversation_id = ? AND superseded_at IS NULL AND payload->>'state' = ? "
                + "AND (payload->>'revision')::int = ? FOR UPDATE", UUID.class, expected.messageId(), conversationId,
                PENDING, expected.revision()).isEmpty()) {
            return ScriptAppend.refused(ScriptOutcome.CHANGED);
        }
        return append(ownerId, conversationId, "card", payloadJson)
                .map(card -> new ScriptAppend(ScriptOutcome.STORED, card, foldOpenScripts(conversationId, card.id())))
                .orElseGet(() -> ScriptAppend.refused(ScriptOutcome.GONE));
    }

    /**
     * Marks the open script card replaced by {@code byMessageId}, which stays as it is; the ids changed. The caller
     * holds the conversation lock. An edit that hides the replacement reads {@code replacedBy} to reopen the card.
     */
    List<UUID> foldOpenScripts(UUID conversationId, UUID byMessageId) {
        return jdbcTemplate.queryForList("UPDATE chat_message SET payload = payload || "
                + "jsonb_build_object('state', ?::text, 'replacedBy', ?::text) WHERE conversation_id = ? "
                + "AND kind = 'card' AND id <> ? AND superseded_at IS NULL AND payload->>'type' = ? "
                + "AND payload->>'state' = ? RETURNING id", UUID.class, REPLACED, byMessageId.toString(),
                conversationId, byMessageId, ScriptCard.TYPE, PENDING);
    }

    /** Writes a member's edit over an open script card still at {@code revision}; the rows changed (0 or 1). */
    int saveScript(UUID messageId, int revision, String cardJson) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || ?::jsonb WHERE id = ? "
                + "AND superseded_at IS NULL AND payload->>'type' = ? AND payload->>'state' = ? "
                + "AND (payload->>'revision')::int = ?", cardJson, messageId, ScriptCard.TYPE, PENDING, revision);
    }

    /**
     * Holds an open script card at {@code revision} for a start, so the script that runs is the one that stays on
     * the card. Also takes a card an earlier start left held; 0 for any other card.
     */
    int claimScript(UUID messageId, int revision) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || "
                + "jsonb_build_object('state', ?::text) WHERE id = ? AND superseded_at IS NULL "
                + "AND payload->>'type' = ? AND payload->>'state' IN (?, ?) AND (payload->>'revision')::int = ?",
                STARTING, messageId, ScriptCard.TYPE, PENDING, STARTING, revision);
    }

    /**
     * Opens a card held for a start that was refused, or sets it aside when another one was opened meanwhile. The
     * caller holds the conversation lock.
     */
    int releaseScript(UUID conversationId, UUID messageId) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || jsonb_build_object('state', "
                + "CASE WHEN EXISTS (SELECT 1 FROM chat_message other WHERE other.conversation_id = ? "
                + "AND other.kind = 'card' AND other.superseded_at IS NULL AND other.payload->>'type' = ? "
                + "AND other.payload->>'state' = ?) THEN ?::text ELSE ?::text END) "
                + "WHERE id = ? AND payload->>'type' = ? AND payload->>'state' = ?", conversationId,
                ScriptCard.TYPE, PENDING, PARKED, PENDING, messageId, ScriptCard.TYPE, STARTING);
    }

    /** Moves a script card from one state to another; 0 when it was not in {@code from}. */
    int moveScript(UUID messageId, String from, String to) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || "
                + "jsonb_build_object('state', ?::text) WHERE id = ? AND superseded_at IS NULL "
                + "AND payload->>'type' = ? AND payload->>'state' = ?", to, messageId, ScriptCard.TYPE, from);
    }

    /** Merges {@code patchJson} into a card that has not started; the number of rows changed (0 or 1). */
    public int amendOpen(UUID messageId, String patchJson) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || ?::jsonb WHERE id = ? "
                + "AND superseded_at IS NULL AND payload->>'state' IN (?, ?)", patchJson, messageId, PENDING,
                IMAGES_EXPIRED);
    }

    /** Marks a pending card {@code images-expired}; 0 when it was not pending. */
    public int markImagesExpired(UUID messageId) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || "
                + "jsonb_build_object('state', ?::text) WHERE id = ? AND superseded_at IS NULL "
                + "AND payload->>'state' = ?", IMAGES_EXPIRED, messageId, PENDING);
    }

    /**
     * Marks an open card started with its run and, in the same update, writes {@code startedWithJson}: the
     * images, product fields or script that run was started with, which replace whatever a confirm that lost the race
     * amended meanwhile. 0 when another confirm already started it or an edit replaced it.
     */
    public int markStarted(UUID messageId, UUID runId, String startedWithJson) {
        return jdbcTemplate.update("UPDATE chat_message SET payload = payload || ?::jsonb || "
                + "jsonb_build_object('state', ?::text, 'runId', ?::text) WHERE id = ? "
                + "AND superseded_at IS NULL AND payload->>'state' IN (?, ?, ?)", startedWithJson, STARTED,
                runId.toString(), messageId, PENDING, IMAGES_EXPIRED, STARTING);
    }
}
