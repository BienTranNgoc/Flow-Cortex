package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.support.request.InboxQuery.InboxFilter;
import com.flowcortex.support.request.InboxQuery.Sort;
import com.flowcortex.support.request.RequestRepository.AssigneeGroup;
import com.flowcortex.support.request.RequestRepository.AttachmentRow;
import com.flowcortex.support.request.RequestRepository.ClaimedReplyMail;
import com.flowcortex.support.request.RequestRepository.ConversationMessageRow;
import com.flowcortex.support.request.RequestRepository.DueReplyMail;
import com.flowcortex.support.request.RequestRepository.FacetRows;
import com.flowcortex.support.request.RequestRepository.MessageRow;
import com.flowcortex.support.request.RequestRepository.RequestRow;
import com.flowcortex.support.request.RequestRepository.SlaCounts;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class RequestRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");
    private static final SlaThresholds THRESHOLDS = new SlaThresholds(24, 18, 5, 3);
    private static final InboxFilter EMPTY_FILTER = new InboxFilter(null, null, null, null, null, false,
            Sort.NEWEST, 0, NOW);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final RequestRepository repository = new RequestRepository(jdbc);

    @Test
    void insertRequestSetsLinkedFlagAndReturnsNumber() {
        UUID id = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(17L);

        assertThat(repository.insertRequest(id, requester, "credit", "Need help", conversation, "vi", NOW))
                .isEqualTo(17L);
        assertThat(repository.insertRequest(id, requester, "credit", "Need help", null, "en", NOW))
                .isEqualTo(17L);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).queryForObject(anyString(), captor.capture(), eq(Long.class));
        assertThat(captor.getAllValues().get(0).getValue("linked")).isEqualTo(true);
        assertThat(captor.getAllValues().get(1).getValue("linked")).isEqualTo(false);
    }

    @Test
    void findersAndListInvokeRequestRowMapperWithNullAndNonNullTimestamps() throws Exception {
        UUID id = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        ResultSet rs = requestResultSet(id, 42L, requester, conversation, assignee, NOW, null);
        stubQueryWithResultSet(rs);

        RequestRow byNumber = repository.findByNumber(42L).orElseThrow();
        assertThat(byNumber.id()).isEqualTo(id);
        assertThat(byNumber.number()).isEqualTo(42L);
        assertThat(byNumber.status()).isEqualTo(RequestStatus.NEW);
        assertThat(byNumber.resolvedAt()).isEqualTo(NOW);
        assertThat(byNumber.resolvedSeenAt()).isNull();

        assertThat(repository.findById(id)).isPresent();
        assertThat(repository.listOfRequester(requester)).hasSize(1);
        assertThat(repository.page(EMPTY_FILTER, THRESHOLDS, 0, 20)).hasSize(1);
        assertThat(repository.seenResolutionsBefore(NOW)).hasSize(1);
        assertThat(repository.seenResolutionsBefore(NOW, 50)).hasSize(1);
    }

    @Test
    void scalarQueriesReturnExpectedValues() {
        UUID id = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE, null);
        assertThat(repository.existsByNumber(5L)).isTrue();
        assertThat(repository.existsOpenFor(requester)).isFalse();
        assertThat(repository.existsOpenFor(requester)).isFalse();

        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(UUID.class))).thenReturn(List.of(id));
        assertThat(repository.findRequestIdOfMessage(messageId)).contains(id);

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(10L, 3L, 7L, 1L, 0L);
        assertThat(repository.count(EMPTY_FILTER, THRESHOLDS)).isEqualTo(10L);
        assertThat(repository.countUnread(requester)).isEqualTo(3L);
        assertThat(repository.countOpen()).isEqualTo(7L);
        assertThat(repository.ownsConversation(conversation, requester)).isTrue();
        assertThat(repository.ownsConversation(conversation, requester)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void slaSummaryMapsOverdueAndDueSoon() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("overdue")).thenReturn(4L);
        when(rs.getLong("due_soon")).thenReturn(9L);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> ((RowMapper<SlaCounts>) inv.getArgument(2)).mapRow(rs, 0));

        SlaCounts counts = repository.slaSummary(EMPTY_FILTER, THRESHOLDS);

        assertThat(counts).isEqualTo(new SlaCounts(4L, 9L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void facetsReadsGroupedBucketsCountsAndPeople() throws Exception {
        UUID caller = UUID.randomUUID();
        UUID staff = UUID.randomUUID();
        ResultSet groupRs = mock(ResultSet.class);
        when(groupRs.getString("bucket")).thenReturn("new", "credit", "today");
        when(groupRs.getLong("total")).thenReturn(5L, 3L, 2L);
        doAnswer(inv -> {
            ((RowCallbackHandler) inv.getArgument(2)).processRow(groupRs);
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));

        ResultSet countsRs = mock(ResultSet.class);
        when(countsRs.getLong(1)).thenReturn(6L);
        when(countsRs.getLong(2)).thenReturn(2L);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> ((RowMapper<long[]>) inv.getArgument(2)).mapRow(countsRs, 0));

        ResultSet peopleRs = mock(ResultSet.class);
        when(peopleRs.getObject("assignee_id", UUID.class)).thenReturn(staff);
        when(peopleRs.getLong("total")).thenReturn(8L);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<AssigneeGroup>) inv.getArgument(2)).mapRow(peopleRs, 0)));

        FacetRows facets = repository.facets(EMPTY_FILTER, caller);

        assertThat(facets.status()).containsEntry("new", 5L);
        assertThat(facets.type()).containsEntry("credit", 3L);
        assertThat(facets.created()).containsEntry("today", 2L);
        assertThat(facets.unassigned()).isEqualTo(6L);
        assertThat(facets.mine()).isEqualTo(2L);
        assertThat(facets.people()).containsExactly(new AssigneeGroup(staff, 8L));
    }

    @Test
    void updatesReturnWhetherRowWasChanged() {
        UUID id = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1, 0, 1, 0, 1, 0, 1, 0, 1, 1);

        assertThat(repository.assign(id, RequestStatus.NEW, RequestStatus.IN_PROGRESS, assignee, NOW)).isTrue();
        assertThat(repository.assign(id, RequestStatus.NEW, RequestStatus.IN_PROGRESS, null, NOW)).isFalse();
        assertThat(repository.move(id, RequestStatus.IN_PROGRESS, RequestStatus.RESOLVED, null, true, NOW)).isTrue();
        assertThat(repository.move(id, RequestStatus.RESOLVED, RequestStatus.CLOSED, "confirmed", null, NOW)).isFalse();
        assertThat(repository.closeSeenResolution(id, "auto_closed", NOW, NOW)).isTrue();
        assertThat(repository.closeSeenResolution(id, "auto_closed", NOW, NOW)).isFalse();
        assertThat(repository.markSeen(id, NOW)).isTrue();
        assertThat(repository.markSeen(id, NOW)).isFalse();

        repository.markReplyMailDue(id, messageId, NOW);
        repository.insertMessage(messageId, id, "member", assignee, "hi", NOW);
    }

    @Test
    @SuppressWarnings("unchecked")
    void replyMailQueriesMapRows() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID requesterId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();

        ResultSet dueRs = mock(ResultSet.class);
        when(dueRs.getObject("id", UUID.class)).thenReturn(requestId);
        when(dueRs.getTimestamp("reply_mail_due_at")).thenReturn(Timestamp.from(NOW));

        ResultSet claimRs = mock(ResultSet.class);
        when(claimRs.getLong("number")).thenReturn(11L);
        when(claimRs.getObject("requester_id", UUID.class)).thenReturn(requesterId);
        when(claimRs.getString("locale")).thenReturn("en");
        when(claimRs.getObject("reply_mail_message_id", UUID.class)).thenReturn(messageId);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<DueReplyMail>) inv.getArgument(2)).mapRow(dueRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<ClaimedReplyMail>) inv.getArgument(2)).mapRow(claimRs, 0)));

        assertThat(repository.dueReplyMails(NOW, 10)).containsExactly(new DueReplyMail(requestId, NOW));
        assertThat(repository.claimReplyMail(requestId, NOW))
                .contains(new ClaimedReplyMail(requestId, 11L, requesterId, "en", messageId));
    }

    @Test
    @SuppressWarnings("unchecked")
    void messagesAttachmentsAndConversationMapRowsAndHandleEmptyAttachments() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();

        assertThat(repository.attachments(List.of())).isEmpty();
        verifyNoInteractions(jdbc);

        repository.insertAttachments(messageId, List.of(
                new StoredAttachment("b", "k1", "image/png", 100L),
                new StoredAttachment("b", "k2", "image/jpeg", 200L)), NOW);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), any(SqlParameterSource.class));

        ResultSet msgRs = mock(ResultSet.class);
        when(msgRs.getObject("id", UUID.class)).thenReturn(messageId);
        when(msgRs.getString("author_kind")).thenReturn("member");
        when(msgRs.getString("body")).thenReturn("hello");
        when(msgRs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        ResultSet attRs = mock(ResultSet.class);
        when(attRs.getObject("message_id", UUID.class)).thenReturn(messageId);
        when(attRs.getInt("position")).thenReturn(1);
        when(attRs.getString("bucket")).thenReturn("b");
        when(attRs.getString("object_key")).thenReturn("k1");
        when(attRs.getString("content_type")).thenReturn("image/png");
        when(attRs.getLong("size_bytes")).thenReturn(100L);

        ResultSet convRs = mock(ResultSet.class);
        when(convRs.getString("role")).thenReturn("user");
        when(convRs.getString("text")).thenReturn("question");
        when(convRs.getString("outcome")).thenReturn("answered");
        when(convRs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<MessageRow>) inv.getArgument(2)).mapRow(msgRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<AttachmentRow>) inv.getArgument(2)).mapRow(attRs, 0)))
                .thenAnswer(inv -> List.of(((RowMapper<ConversationMessageRow>) inv.getArgument(2)).mapRow(convRs, 0)));

        assertThat(repository.messages(requestId))
                .containsExactly(new MessageRow(messageId, "member", "hello", NOW));
        assertThat(repository.attachments(List.of(messageId)))
                .containsExactly(new AttachmentRow(messageId, 1, "b", "k1", "image/png", 100L));
        assertThat(repository.conversation(conversationId))
                .containsExactly(new ConversationMessageRow("user", "question", "answered", NOW));
    }

    @SuppressWarnings("unchecked")
    private void stubQueryWithResultSet(ResultSet rs) {
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<RequestRow>) inv.getArgument(2)).mapRow(rs, 0)));
    }

    private static ResultSet requestResultSet(UUID id, long number, UUID requester, UUID conversation, UUID assignee,
            Instant resolvedAt, Instant resolvedSeenAt) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getLong("number")).thenReturn(number);
        when(rs.getObject("requester_id", UUID.class)).thenReturn(requester);
        when(rs.getString("type")).thenReturn("credit");
        when(rs.getString("subject")).thenReturn("Subject");
        when(rs.getString("status")).thenReturn("new");
        when(rs.getObject("ai_conversation_id", UUID.class)).thenReturn(conversation);
        when(rs.getBoolean("ai_conversation_linked")).thenReturn(true);
        when(rs.getBoolean("member_unread")).thenReturn(true);
        when(rs.getTimestamp("last_activity_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("resolved_at")).thenReturn(resolvedAt == null ? null : Timestamp.from(resolvedAt));
        when(rs.getTimestamp("resolved_seen_at"))
                .thenReturn(resolvedSeenAt == null ? null : Timestamp.from(resolvedSeenAt));
        when(rs.getString("closed_reason")).thenReturn(null);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getObject("assignee_id", UUID.class)).thenReturn(assignee);
        when(rs.getString("locale")).thenReturn("vi");
        return rs;
    }
}
