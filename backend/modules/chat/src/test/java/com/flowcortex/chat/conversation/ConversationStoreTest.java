package com.flowcortex.chat.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationQuery.FolderFilter;
import com.flowcortex.chat.conversation.ConversationQuery.Pinned;
import com.flowcortex.chat.conversation.ConversationStore.ConversationPage;
import com.flowcortex.chat.conversation.ConversationStore.GroupCounts;
import com.flowcortex.chat.conversation.ConversationStore.ListedConversation;
import com.flowcortex.chat.conversation.ConversationStore.StoredConversation;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.conversation.ListCursor.Sort;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class ConversationStoreTest {

    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-01T11:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ConversationStore store = new ConversationStore(jdbc);

    private final UUID owner = UUID.randomUUID();
    private final UUID convId = UUID.randomUUID();
    private final UUID folderId = UUID.randomUUID();

    private ResultSet listedRow(UUID id, Instant activity, boolean pinned, UUID folder, String preview, boolean trunc)
            throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("title")).thenReturn("Title");
        when(rs.getTimestamp("last_activity_at")).thenReturn(Timestamp.from(activity));
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(T1));
        when(rs.getBoolean("pinned")).thenReturn(pinned);
        when(rs.getObject("folder_id", UUID.class)).thenReturn(folder);
        when(rs.getString("preview")).thenReturn(preview);
        when(rs.getBoolean("preview_truncated")).thenReturn(trunc);
        return rs;
    }

    @Test
    @SuppressWarnings("unchecked")
    void listBuildsNewestPageWithCursorAndNextPageToken() throws Exception {
        UUID id2 = UUID.randomUUID();
        ResultSet r1 = listedRow(convId, T2, true, folderId, "hello", false);
        ResultSet r2 = listedRow(id2, T1, true, folderId, "world", true);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sql.capture(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            RowMapper<ListedConversation> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(r1, 0), mapper.mapRow(r2, 1));
        });

        ListCursor cursor = new ListCursor(Sort.NEWEST, T2.plusSeconds(60), UUID.randomUUID());
        ConversationQuery query = new ConversationQuery(1, Sort.NEWEST, cursor, Pinned.ONLY,
                new FolderFilter(false, folderId), List.of("video"));

        ConversationPage page = store.list(owner, query);

        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().preview()).isEqualTo("hello");
        assertThat(page.next()).isEqualTo(new ListCursor(Sort.NEWEST, T2, convId));
        assertThat(sql.getValue())
                .contains("AND c.pinned")
                .contains("AND c.folder_id = ?")
                .contains("chat_search_fold")
                .contains("AND (c.last_activity_at, c.id) <")
                .contains("ORDER BY c.last_activity_at DESC, c.id DESC");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listBuildsOldestPageWithoutMoreRowsAndUnfiledExcludePinnedFilters() throws Exception {
        ResultSet r1 = listedRow(convId, T1, false, null, null, false);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sql.capture(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            RowMapper<ListedConversation> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(r1, 0));
        });

        ListCursor cursor = new ListCursor(Sort.OLDEST, T1.minusSeconds(60), UUID.randomUUID());
        ConversationQuery query = new ConversationQuery(5, Sort.OLDEST, cursor, Pinned.EXCLUDE,
                FolderFilter.NONE, List.of());

        ConversationPage page = store.list(owner, query);

        assertThat(page.items()).hasSize(1);
        assertThat(page.next()).isNull();
        assertThat(sql.getValue())
                .contains("AND NOT c.pinned")
                .contains("AND c.folder_id IS NULL")
                .contains("AND (c.last_activity_at, c.id) >")
                .contains("ORDER BY c.last_activity_at, c.id LIMIT ?");
    }

    @Test
    @SuppressWarnings("unchecked")
    void listWithNoCursorAndAnyFiltersOmitsOptionalClauses() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        when(jdbc.query(sql.capture(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        ConversationQuery query = new ConversationQuery(10, Sort.NEWEST, null, Pinned.ANY,
                FolderFilter.ANY, List.of());
        ConversationPage page = store.list(owner, query);

        assertThat(page.items()).isEmpty();
        assertThat(page.next()).isNull();
        assertThat(sql.getValue())
                .doesNotContain("AND c.pinned")
                .doesNotContain("AND NOT c.pinned")
                .doesNotContain("c.folder_id IS NULL")
                .doesNotContain("AND (c.last_activity_at, c.id)");
    }

    @Test
    @SuppressWarnings("unchecked")
    void countsMapsGroupCountsRow() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("total")).thenReturn(10);
        when(rs.getInt("pinned")).thenReturn(2);
        when(rs.getInt("today")).thenReturn(3);
        when(rs.getInt("last7_days")).thenReturn(4);
        when(rs.getInt("earlier")).thenReturn(1);

        when(jdbc.queryForObject(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            RowMapper<GroupCounts> mapper = inv.getArgument(1);
            return mapper.mapRow(rs, 0);
        });

        GroupCounts counts = store.counts(owner, List.of("a"), new FolderFilter(false, null), T2, T1);
        assertThat(counts).isEqualTo(new GroupCounts(10, 2, 3, 4, 1));
    }

    @Test
    @SuppressWarnings("unchecked")
    void setPinnedCreateRenameDeleteAndFindOperateOnOwnerRows() throws Exception {
        ResultSet rs = listedRow(convId, T1, true, null, null, false);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(true), eq(convId), eq(owner))).thenAnswer(inv -> {
            RowMapper<StoredConversation> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.setPinned(owner, convId, true)).isPresent();

        StoredConversation created = store.create(owner, convId, "Hello");
        assertThat(created.id()).isEqualTo(convId);
        assertThat(created.title()).isEqualTo("Hello");
        assertThat(created.pinned()).isFalse();
        assertThat(created.folderId()).isNull();
        verify(jdbc).update(anyString(), eq(convId), eq(owner), eq("Hello"), any(Timestamp.class),
                any(Timestamp.class), any(Timestamp.class));

        when(jdbc.update(anyString(), eq("Renamed"), eq(convId), eq(owner))).thenReturn(0, 1);
        assertThat(store.rename(owner, convId, "Renamed")).isEmpty();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(convId), eq(owner))).thenAnswer(inv -> {
            RowMapper<StoredConversation> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.rename(owner, convId, "Renamed")).isPresent();

        when(jdbc.update(anyString(), eq(convId), eq(owner))).thenReturn(1, 0);
        assertThat(store.delete(owner, convId)).isTrue();
        assertThat(store.delete(owner, convId)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void messagesReturnsEmptyWhenUnownedAndMapsRowsWhenOwned() throws Exception {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(convId), eq(owner)))
                .thenReturn(Boolean.FALSE, Boolean.TRUE);
        assertThat(store.messages(owner, convId)).isEmpty();

        UUID msgId = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(msgId);
        when(rs.getInt("seq")).thenReturn(1);
        when(rs.getString("role")).thenReturn("user");
        when(rs.getString("kind")).thenReturn("text");
        when(rs.getString("body")).thenReturn("hi");
        when(rs.getString("payload")).thenReturn(null);
        when(rs.getString("status")).thenReturn("done");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(T1));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(convId))).thenAnswer(inv -> {
            RowMapper<StoredMessage> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(store.messages(owner, convId)).contains(List.of(
                new StoredMessage(msgId, 1, "user", "text", "hi", null, "done", T1)));
    }
}
