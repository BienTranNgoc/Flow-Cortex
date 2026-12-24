package com.flowcortex.chat.cards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class CardStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CardStore store = new CardStore(jdbc);

    private final UUID owner = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID messageId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();

    private ResultSet messageRow(UUID id, int seq, String kind, String payload) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getInt("seq")).thenReturn(seq);
        when(rs.getString("role")).thenReturn("assistant");
        when(rs.getString("kind")).thenReturn(kind);
        when(rs.getString("body")).thenReturn(null);
        when(rs.getString("payload")).thenReturn(payload);
        when(rs.getString("status")).thenReturn("done");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }

    @Test
    void conversationOwnedHandlesTrueAndFalse() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversation), eq(owner)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);

        assertThat(store.conversationOwned(owner, conversation)).isTrue();
        assertThat(store.conversationOwned(owner, conversation)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void cardAndAppendMapStoredMessageAndHandleMissingConversation() throws Exception {
        ResultSet rs = messageRow(messageId, 3, "card", "{\"state\":\"pending\"}");
        when(jdbc.query(anyString(), any(RowMapper.class), eq(messageId), eq(conversation))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(store.card(conversation, messageId)).contains(
                new StoredMessage(messageId, 3, "assistant", "card", null, "{\"state\":\"pending\"}", "done", NOW));

        when(jdbc.queryForList(anyString(), eq(Integer.class), eq(conversation), eq(owner)))
                .thenReturn(List.of(), List.of(4));
        assertThat(store.append(owner, conversation, "run", "{}")).isEmpty();

        ResultSet appendedRs = messageRow(messageId, 4, "run", "{}");
        when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(appendedRs, 0));
        });

        assertThat(store.append(owner, conversation, "run", "{}")).contains(
                new StoredMessage(messageId, 4, "assistant", "run", null, "{}", "done", NOW));
        verify(jdbc).update(anyString(), any(UUID.class), eq(conversation), eq(4), eq("run"), eq("{}"));
    }

    @Test
    void amendOpenMarkImagesExpiredAndMarkStartedPassExpectedStates() {
        when(jdbc.update(anyString(), eq("{\"a\":1}"), eq(messageId), eq(CardStore.PENDING),
                eq(CardStore.IMAGES_EXPIRED))).thenReturn(1);
        assertThat(store.amendOpen(messageId, "{\"a\":1}")).isEqualTo(1);

        when(jdbc.update(anyString(), eq(CardStore.IMAGES_EXPIRED), eq(messageId), eq(CardStore.PENDING)))
                .thenReturn(1);
        assertThat(store.markImagesExpired(messageId)).isEqualTo(1);

        when(jdbc.update(anyString(), eq("{}"), eq(CardStore.STARTED), eq(runId.toString()), eq(messageId),
                eq(CardStore.PENDING), eq(CardStore.IMAGES_EXPIRED), eq(CardStore.STARTING))).thenReturn(1);
        assertThat(store.markStarted(messageId, runId, "{}")).isEqualTo(1);
    }
}
