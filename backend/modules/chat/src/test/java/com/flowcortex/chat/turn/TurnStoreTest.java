package com.flowcortex.chat.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.TurnStore.AnswerRow;
import com.flowcortex.chat.turn.TurnStore.Claim;
import com.flowcortex.chat.turn.TurnStore.Stuck;
import com.flowcortex.chat.turn.TurnStore.Turn;
import com.flowcortex.chat.web.ChatProblemException;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class TurnStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final TurnStore store = new TurnStore(jdbc);

    private final UUID owner = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID messageId = UUID.randomUUID();

    @Test
    void claimKeyDeletesExpiredAndReturnsWhetherInsertSucceeded() {
        when(jdbc.update(anyString(), eq(owner), eq("k1"), eq("h1"), eq(conversation), eq(messageId)))
                .thenReturn(1, 0);

        assertThat(store.claimKey(owner, "k1", "h1", conversation, messageId, NOW)).isTrue();
        assertThat(store.claimKey(owner, "k1", "h1", conversation, messageId, NOW)).isFalse();
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), eq(owner), eq("k1"), eq(Timestamp.from(NOW)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimMapsStoredRowAndEmptyResult() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("request_hash")).thenReturn("hash");
        when(rs.getObject("conversation_id", UUID.class)).thenReturn(conversation);
        when(rs.getObject("message_id", UUID.class)).thenReturn(messageId);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner), eq("k1"))).thenAnswer(inv -> {
            RowMapper<Claim> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(store.claim(owner, "k1")).contains(new Claim("hash", conversation, messageId));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner), eq("missing"))).thenReturn(List.of());
        assertThat(store.claim(owner, "missing")).isEmpty();
    }

    @Test
    void conversationOwnedAndHasUserMessageAndHasMessageAfterHandleBooleanResults() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversation), eq(owner)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE, null);
        assertThat(store.conversationOwned(owner, conversation)).isTrue();
        assertThat(store.conversationOwned(owner, conversation)).isFalse();
        assertThat(store.conversationOwned(owner, conversation)).isFalse();

        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversation)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);
        assertThat(store.hasUserMessage(conversation)).isTrue();
        assertThat(store.hasUserMessage(conversation)).isFalse();

        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversation), eq(3)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);
        assertThat(store.hasMessageAfter(conversation, 3)).isTrue();
        assertThat(store.hasMessageAfter(conversation, 3)).isFalse();
    }

    @Test
    void editableSeqHasStreamingAndSupersedeFromReturnWhatTheStatementsSay() {
        when(jdbc.queryForList(anyString(), eq(Integer.class), eq(messageId), eq(conversation)))
                .thenReturn(List.of(3), List.of());
        assertThat(store.editableSeq(conversation, messageId)).contains(3);
        assertThat(store.editableSeq(conversation, messageId)).isEmpty();

        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversation)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);
        assertThat(store.hasStreaming(conversation)).isTrue();
        assertThat(store.hasStreaming(conversation)).isFalse();

        when(jdbc.update(anyString(), eq(conversation), eq(3))).thenReturn(4);
        assertThat(store.supersedeFrom(conversation, 3)).isEqualTo(4);

        when(jdbc.queryForList(anyString(), eq(String.class), eq(messageId), eq(conversation)))
                .thenReturn(List.of("hello"));
        assertThat(store.openingText(conversation, messageId)).contains("hello");
        store.retitle(conversation, "Old", "New");
        verify(jdbc).update(anyString(), eq("New"), eq(conversation), eq("Old"));
    }

    @Test
    void allocateSeqReturnsReservedFirstSeqOrEmpty() {
        when(jdbc.queryForList(anyString(), eq(Integer.class), eq(2), eq(conversation), eq(owner), eq(2)))
                .thenReturn(List.of(5), List.of());

        assertThat(store.allocateSeq(owner, conversation, 2)).contains(5);
        assertThat(store.allocateSeq(owner, conversation, 2)).isEmpty();
    }

    @Test
    void insertUserMessageSetChargeDayRetitleDefaultCheckpointFinishPurgeInvokeUpdates() {
        store.insertUserMessage(messageId, conversation, 1, "hello", "{}", "h1");
        verify(jdbc).update(anyString(), eq(messageId), eq(conversation), eq(1), eq("hello"), eq("{}"), eq("h1"));

        store.setChargeDay(messageId, DAY);
        verify(jdbc).update(anyString(), eq(DAY), eq(messageId));

        store.retitleDefault(conversation, "New", "Default EN", "Default VI");
        verify(jdbc).update(anyString(), eq("New"), eq(conversation), eq("Default EN"), eq("Default VI"));

        when(jdbc.update(anyString(), eq("partial"), eq(messageId))).thenReturn(1);
        assertThat(store.checkpoint(messageId, "partial")).isEqualTo(1);

        when(jdbc.update(anyString(), eq("done"), eq("final"), eq("{}"), eq(messageId))).thenReturn(1);
        assertThat(store.finish(messageId, "done", "final", "{}")).isEqualTo(1);

        when(jdbc.update(anyString(), eq(Timestamp.from(NOW)))).thenReturn(4);
        assertThat(store.purgeIdempotency(NOW)).isEqualTo(4);
    }

    @Test
    void insertAssistantTranslatesStreamingDuplicateAndRethrowsOtherDuplicates() {
        store.insertAssistant(messageId, conversation, 2, NOW, "h1");
        verify(jdbc).update(anyString(), eq(messageId), eq(conversation), eq(2), eq(Timestamp.from(NOW)), eq("h1"));

        DuplicateKeyException streamingDup = new DuplicateKeyException("dup",
                new RuntimeException("violates unique constraint uq_chat_message_streaming"));
        when(jdbc.update(anyString(), eq(messageId), eq(conversation), eq(2), eq(Timestamp.from(NOW)), eq("h2")))
                .thenThrow(streamingDup);
        assertThatThrownBy(() -> store.insertAssistant(messageId, conversation, 2, NOW, "h2"))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("chat-turn-in-progress");
                });

        DuplicateKeyException otherDup = new DuplicateKeyException("dup",
                new RuntimeException("violates unique constraint uq_other"));
        when(jdbc.update(anyString(), eq(messageId), eq(conversation), eq(2), eq(Timestamp.from(NOW)), eq("h3")))
                .thenThrow(otherDup);
        assertThatThrownBy(() -> store.insertAssistant(messageId, conversation, 2, NOW, "h3"))
                .isSameAs(otherDup);
    }

    @Test
    @SuppressWarnings("unchecked")
    void messageUserMessageBeforeAndAnswerRowMapRows() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(messageId);
        when(rs.getInt("seq")).thenReturn(2);
        when(rs.getString("role")).thenReturn("assistant");
        when(rs.getString("kind")).thenReturn("text");
        when(rs.getString("body")).thenReturn("hi");
        when(rs.getString("payload")).thenReturn("{}");
        when(rs.getString("status")).thenReturn("done");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(messageId))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.message(messageId))
                .contains(new StoredMessage(messageId, 2, "assistant", "text", "hi", "{}", "done", NOW));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversation), eq(3))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.userMessageBefore(conversation, 3)).isPresent();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(messageId), eq(conversation))).thenAnswer(inv -> {
            RowMapper<AnswerRow> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.answerRow(conversation, messageId))
                .contains(new AnswerRow(2, "assistant", "text", "done"));
    }

    @Test
    void requestStopAndStopRequestedReturnExpectedValues() {
        when(jdbc.update(anyString(), eq(messageId), eq(conversation))).thenReturn(1);
        assertThat(store.requestStop(conversation, messageId)).isEqualTo(1);

        when(jdbc.queryForList(anyString(), eq(Boolean.class), eq(messageId)))
                .thenReturn(List.of(Boolean.TRUE), List.of());
        assertThat(store.stopRequested(messageId)).contains(true);
        assertThat(store.stopRequested(messageId)).isEmpty();
    }

    /** What the statement selects from real rows is checked in ChatCardsIT. */
    @Test
    void latestAttachmentsReadsOnlyLiveMemberMessagesOfTheConversationInsideTheWindow() {
        when(jdbc.queryForList(anyString(), eq(String.class), eq(conversation), eq(5), eq(20)))
                .thenReturn(List.of("{\"attachments\":[]}"), List.of());

        assertThat(store.latestAttachments(conversation, 5, 20)).isEqualTo("{\"attachments\":[]}");
        assertThat(store.latestAttachments(conversation, 5, 20)).isNull();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(2)).queryForList(sql.capture(), eq(String.class), eq(conversation),
                eq(5), eq(20));
        assertThat(sql.getValue()).contains("conversation_id = ? AND seq <= ? AND superseded_at IS NULL "
                + "ORDER BY seq DESC LIMIT ?", "role = 'user'");
    }

    @Test
    @SuppressWarnings("unchecked")
    void windowMapsTurnsAndReversesOrderToOldestFirst() throws Exception {
        ResultSet rs1 = mock(ResultSet.class);
        when(rs1.getString("role")).thenReturn("assistant");
        when(rs1.getString("kind")).thenReturn("card");
        when(rs1.getString("status")).thenReturn("done");
        when(rs1.getString("body")).thenReturn(null);
        when(rs1.getString("attachment_names")).thenReturn(null);
        when(rs1.getString("card_name")).thenReturn("Echo");
        when(rs1.getString("card_state")).thenReturn("started");
        when(rs1.getString("run_id")).thenReturn("r1");

        ResultSet rs2 = mock(ResultSet.class);
        when(rs2.getString("role")).thenReturn("user");
        when(rs2.getString("kind")).thenReturn("text");
        when(rs2.getString("status")).thenReturn("done");
        when(rs2.getString("body")).thenReturn("go");
        when(rs2.getString("attachment_names")).thenReturn("a.png");

        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversation), eq(5), eq(10))).thenAnswer(inv -> {
            RowMapper<Turn> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs1, 0), mapper.mapRow(rs2, 1));
        });

        List<Turn> turns = store.window(conversation, 5, 10);
        assertThat(turns).hasSize(2);
        assertThat(turns.getFirst().role()).isEqualTo("user");
        assertThat(turns.getFirst().attachmentNames()).isEqualTo("a.png");
        assertThat(turns.getLast().cardName()).isEqualTo("Echo");
    }

    @Test
    @SuppressWarnings("unchecked")
    void stuckMapsBothPresentAndNullChargeDay() throws Exception {
        ResultSet withDay = mock(ResultSet.class);
        when(withDay.getObject("id", UUID.class)).thenReturn(messageId);
        when(withDay.getObject("conversation_id", UUID.class)).thenReturn(conversation);
        when(withDay.getObject("owner_id", UUID.class)).thenReturn(owner);
        when(withDay.getDate("charge_day")).thenReturn(Date.valueOf(DAY));

        UUID msg2 = UUID.randomUUID();
        ResultSet withoutDay = mock(ResultSet.class);
        when(withoutDay.getObject("id", UUID.class)).thenReturn(msg2);
        when(withoutDay.getObject("conversation_id", UUID.class)).thenReturn(conversation);
        when(withoutDay.getObject("owner_id", UUID.class)).thenReturn(owner);
        when(withoutDay.getDate("charge_day")).thenReturn(null);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(Timestamp.from(NOW)))).thenAnswer(inv -> {
            RowMapper<Stuck> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(withDay, 0), mapper.mapRow(withoutDay, 1));
        });

        List<Stuck> stuck = store.stuck(NOW);
        assertThat(stuck).containsExactly(
                new Stuck(messageId, conversation, owner, DAY),
                new Stuck(msg2, conversation, owner, null));
    }
}
