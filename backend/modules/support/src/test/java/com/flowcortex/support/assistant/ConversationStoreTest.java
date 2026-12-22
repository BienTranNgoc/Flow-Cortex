package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.support.assistant.ConversationStore.StoredConversation;
import com.flowcortex.support.assistant.ConversationStore.StoredMessage;
import com.flowcortex.support.web.SupportProblemException;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;

class ConversationStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-19T08:20:00Z");
    private static final StoredMessage QUESTION = new StoredMessage("user", "q", null, List.of(), NOW);
    private static final StoredMessage ANSWER = new StoredMessage("assistant", "a", "answered", List.of(), NOW);

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final ConversationStore store = new ConversationStore(jdbcTemplate);

    @Test
    void continuingAConversationTouchesItOnlyForItsOwner() {
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        UUID conversation = UUID.randomUUID();
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        assertThat(store.append(member, conversation, QUESTION, ANSWER)).isEqualTo(conversation);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).update(sql.capture(), args.capture());
        assertThat(sql.getValue()).contains("WHERE id = ? AND owner_user_id = ?");
        assertThat(args.getValue()).endsWith(conversation, member.userId());
    }

    @Test
    void userMessagesReturnsTheLatestInOrder() {
        UUID conversation = UUID.randomUUID();
        List<String> newestFirst = List.of("q12", "q11", "q10", "q9", "q8", "q7", "q6", "q5", "q4", "q3");
        when(jdbcTemplate.queryForList(anyString(), eq(String.class), any(Object[].class))).thenReturn(newestFirst);

        List<String> messages = store.userMessages(conversation, 10);

        assertThat(messages).containsExactly("q3", "q4", "q5", "q6", "q7", "q8", "q9", "q10", "q11", "q12");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbcTemplate).queryForList(sql.capture(), eq(String.class), args.capture());
        assertThat(sql.getValue()).contains("role = 'user'").contains("ORDER BY created_at DESC LIMIT ?");
        assertThat(args.getValue()).containsExactly(conversation, 10);
    }

    @Test
    void userMessagesOfNoConversationIsEmptyWithoutAQuery() {
        assertThat(store.userMessages(null, 10)).isEmpty();

        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void aConversationGoneOrNotOwnedIsNotFoundAndGetsNoMessages() {
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(0);

        assertThatThrownBy(() -> store.append(new Asker.Guest("s", "n"), UUID.randomUUID(), QUESTION, ANSWER))
                .isInstanceOfSatisfying(SupportProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("conversation-not-found"));
        verify(jdbcTemplate, never()).update(any(PreparedStatementCreator.class));
    }

    @Test
    void ownsChecksOwnerColumnForMemberAndGuest() {
        UUID convId = UUID.randomUUID();
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        Asker.Guest guest = new Asker.Guest("sess", "net");
        when(jdbcTemplate.queryForList(anyString(), eq(UUID.class), eq(convId), eq(member.userId())))
                .thenReturn(List.of(convId));
        when(jdbcTemplate.queryForList(anyString(), eq(UUID.class), eq(convId), eq(guest.sessionHash())))
                .thenReturn(List.of());

        assertThat(store.owns(member, convId)).isTrue();
        assertThat(store.owns(guest, convId)).isFalse();
    }

    @Test
    void appendWithNullConversationStartsNewConversationAndInsertsBothMessages() throws Exception {
        Asker.Guest guest = new Asker.Guest("sess", "net");
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array sqlArray = mock(Array.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(connection.createArrayOf(eq("text"), any(Object[].class))).thenReturn(sqlArray);
        when(jdbcTemplate.update(any(PreparedStatementCreator.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            psc.createPreparedStatement(connection);
            return 1;
        });

        UUID created = store.append(guest, null, QUESTION,
                new StoredMessage("assistant", "a", "answered", List.of("slug-1"), NOW));

        assertThat(created).isNotNull();
        verify(jdbcTemplate).update(anyString(), eq(created), eq("sess"), any(Timestamp.class), any(Timestamp.class),
                any(Timestamp.class));
        verify(statement, org.mockito.Mockito.times(2)).setArray(6, sqlArray);
    }

    @Test
    @SuppressWarnings("unchecked")
    void latestReturnsEmptyWhenNoneAndMapsMessagesWithNullAndNonNullSlugs() throws Exception {
        Asker.Member member = new Asker.Member(UUID.randomUUID());
        UUID convId = UUID.randomUUID();
        when(jdbcTemplate.queryForList(anyString(), eq(UUID.class), eq(member.userId())))
                .thenReturn(List.of(), List.of(convId));

        assertThat(store.latest(member)).isEmpty();

        ResultSet rsWithSlugs = mock(ResultSet.class);
        Array slugsArray = mock(Array.class);
        when(slugsArray.getArray()).thenReturn(new String[] {"s1", "s2"});
        when(rsWithSlugs.getString("role")).thenReturn("assistant");
        when(rsWithSlugs.getString("text")).thenReturn("answer");
        when(rsWithSlugs.getString("outcome")).thenReturn("answered");
        when(rsWithSlugs.getArray("cited_slugs")).thenReturn(slugsArray);
        when(rsWithSlugs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        ResultSet rsWithoutSlugs = mock(ResultSet.class);
        when(rsWithoutSlugs.getString("role")).thenReturn("user");
        when(rsWithoutSlugs.getString("text")).thenReturn("question");
        when(rsWithoutSlugs.getString("outcome")).thenReturn(null);
        when(rsWithoutSlugs.getArray("cited_slugs")).thenReturn(null);
        when(rsWithoutSlugs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(convId))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rsWithoutSlugs, 0), mapper.mapRow(rsWithSlugs, 1));
        });

        Optional<StoredConversation> latest = store.latest(member);

        assertThat(latest).isPresent();
        assertThat(latest.get().id()).isEqualTo(convId);
        assertThat(latest.get().messages()).hasSize(2);
        assertThat(latest.get().messages().get(0).citedSlugs()).isEmpty();
        assertThat(latest.get().messages().get(1).citedSlugs()).containsExactly("s1", "s2");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishedTitlesHandlesEmptyAndMapsNonEmptySlugs() throws Exception {
        assertThat(store.publishedTitles(Set.of())).isEmpty();

        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        Array sqlArray = mock(Array.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(connection.createArrayOf(eq("text"), any(Object[].class))).thenReturn(sqlArray);

        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("slug")).thenReturn("nap-credit");
        when(rs.getString("title")).thenReturn("Nạp credit");

        when(jdbcTemplate.query(any(PreparedStatementCreator.class), any(RowMapper.class))).thenAnswer(inv -> {
            ((PreparedStatementCreator) inv.getArgument(0)).createPreparedStatement(connection);
            RowMapper<String[]> mapper = inv.getArgument(1);
            return List.<String[]>of(mapper.mapRow(rs, 0));
        });

        Map<String, String> titles = store.publishedTitles(Set.of("nap-credit"));

        assertThat(titles).containsExactlyEntriesOf(Map.of("nap-credit", "Nạp credit"));
    }
}
