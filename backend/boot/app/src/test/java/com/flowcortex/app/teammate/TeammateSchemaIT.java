package com.flowcortex.app.teammate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class TeammateSchemaIT extends AbstractPostgresBootTest {

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM teammate_message_reaction");
        jdbc.update("DELETE FROM teammate_deliverable_comment");
        jdbc.update("DELETE FROM teammate_routine");
        jdbc.update("DELETE FROM teammate_lesson");
        jdbc.update("DELETE FROM teammate_artifact");
        jdbc.update("DELETE FROM teammate_tool_call");
        jdbc.update("DELETE FROM teammate_turn");
        jdbc.update("DELETE FROM teammate_message");
        jdbc.update("DELETE FROM teammate_thread_member");
        jdbc.update("DELETE FROM teammate_thread");
        jdbc.update("DELETE FROM teammate_bot");
        jdbc.update("DELETE FROM credit_reservation WHERE source_kind = 'schema_it'");
    }

    @Test
    void creditReservationCheckConstraintsAreEnforced() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO credit_reservation (id, user_id, source_kind, source_id, reserved_amount, status) "
                        + "VALUES (?, ?, 'schema_it', ?, 0, 'reserved')",
                id, userId, sourceId)).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO credit_reservation (id, user_id, source_kind, source_id, reserved_amount, settled_amount, status) "
                        + "VALUES (?, ?, 'schema_it', ?, 10, 11, 'settled')",
                id, userId, sourceId)).isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO credit_reservation (id, user_id, source_kind, source_id, reserved_amount, status) "
                        + "VALUES (?, ?, 'schema_it', ?, 10, 'bogus')",
                id, userId, sourceId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void activeRootTurnUniquenessAllowsChildTurnsAndNewRootAfterCompletion() {
        UUID ownerId = UUID.randomUUID();
        UUID botId = insertBot(ownerId);
        UUID threadId = insertThread(ownerId, botId);

        UUID root1 = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_turn (id, thread_id, bot_id, owner_id, status) VALUES (?, ?, ?, ?, 'running')",
                root1, threadId, botId, ownerId);

        // Second active root turn on the same thread is rejected
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO teammate_turn (id, thread_id, bot_id, owner_id, status) VALUES (?, ?, ?, ?, 'queued')",
                UUID.randomUUID(), threadId, botId, ownerId))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Child turn while root is running is allowed
        UUID child = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_turn (id, thread_id, bot_id, owner_id, parent_turn_id, root_turn_id, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 'running')",
                child, threadId, botId, ownerId, root1, root1);

        // Completing root1 allows a second root turn on the same thread
        jdbc.update("UPDATE teammate_turn SET status = 'completed', finished_at = now() WHERE id = ?", root1);
        UUID root2 = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_turn (id, thread_id, bot_id, owner_id, status) VALUES (?, ?, ?, ?, 'queued')",
                root2, threadId, botId, ownerId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM teammate_turn WHERE thread_id = ?", Integer.class,
                threadId)).isEqualTo(3);
    }

    @Test
    void messageSeqAndReactionAndLessonScopeUniquenessAreEnforced() {
        UUID ownerId = UUID.randomUUID();
        UUID botId = insertBot(ownerId);
        UUID threadId = insertThread(ownerId, botId);

        UUID msg1 = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_message (id, thread_id, seq, author_kind, body) VALUES (?, ?, 1, 'user', 'hi')",
                msg1, threadId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO teammate_message (id, thread_id, seq, author_kind, body) VALUES (?, ?, 1, 'bot', 'dup')",
                UUID.randomUUID(), threadId)).isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("INSERT INTO teammate_message_reaction (id, message_id, user_id, emoji) VALUES (?, ?, ?, 'thumbs_up')",
                UUID.randomUUID(), msg1, ownerId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO teammate_message_reaction (id, message_id, user_id, emoji) VALUES (?, ?, ?, 'thumbs_up')",
                UUID.randomUUID(), msg1, ownerId)).isInstanceOf(DataIntegrityViolationException.class);

        // Global lesson uniqueness even when space_id and bot_id are NULL
        jdbc.update("INSERT INTO teammate_lesson (id, owner_id, scope, lesson_key, label, value) "
                        + "VALUES (?, ?, 'global', 'voice_tone', 'Tone', 'Warm')",
                UUID.randomUUID(), ownerId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO teammate_lesson (id, owner_id, scope, lesson_key, label, value) "
                        + "VALUES (?, ?, 'global', 'voice_tone', 'Tone', 'Direct')",
                UUID.randomUUID(), ownerId)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID insertBot(UUID ownerId) {
        UUID botId = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_bot (id, owner_id, kind, name) VALUES (?, ?, 'custom', 'Editor')",
                botId, ownerId);
        return botId;
    }

    private UUID insertThread(UUID ownerId, UUID botId) {
        UUID threadId = UUID.randomUUID();
        jdbc.update("INSERT INTO teammate_thread (id, owner_id, bot_id, kind) VALUES (?, ?, ?, 'dm')",
                threadId, ownerId, botId);
        return threadId;
    }
}
