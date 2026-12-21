package com.flowcortex.chat.folder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationStore.StoredConversation;
import com.flowcortex.chat.folder.FolderStore.Missing;
import com.flowcortex.chat.folder.FolderStore.MoveResult;
import com.flowcortex.chat.folder.FolderStore.StoredFolder;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

class FolderStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FolderStore store = new FolderStore(jdbc);

    private final UUID owner = UUID.randomUUID();
    private final UUID folderId = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();

    private ResultSet folderRow(UUID id, String name, int count) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("name")).thenReturn(name);
        when(rs.getInt("conversation_count")).thenReturn(count);
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        return rs;
    }

    private ResultSet conversationRow(UUID folder) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(conversationId);
        when(rs.getString("title")).thenReturn("Chat");
        when(rs.getTimestamp("last_activity_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(NOW));
        when(rs.getBoolean("pinned")).thenReturn(false);
        when(rs.getObject("folder_id", UUID.class)).thenReturn(folder);
        return rs;
    }

    @Test
    @SuppressWarnings("unchecked")
    void listMapsStoredFolders() throws Exception {
        ResultSet rs = folderRow(folderId, "Work", 3);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(owner))).thenAnswer(inv -> {
            RowMapper<StoredFolder> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(store.list(owner)).containsExactly(new StoredFolder(folderId, "Work", 3, NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void createRespectsCapAndReturnsInsertedFolder() throws Exception {
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            handler.processRow(mock(ResultSet.class));
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), eq(owner.toString()));

        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(owner))).thenReturn(5, 2);
        assertThat(store.create(owner, FolderName.parse("Work"), 5)).isEmpty();

        ResultSet rs = folderRow(folderId, "Work", 0);
        when(jdbc.query(anyString(), any(RowMapper.class), any(UUID.class), eq(owner))).thenAnswer(inv -> {
            RowMapper<StoredFolder> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(store.create(owner, FolderName.parse("Work"), 5))
                .contains(new StoredFolder(folderId, "Work", 0, NOW));
    }

    @Test
    @SuppressWarnings("unchecked")
    void renameReturnsEmptyWhenMissingAndUpdatedFolderWhenPresent() throws Exception {
        when(jdbc.update(anyString(), eq("New"), eq(folderId), eq(owner))).thenReturn(0, 1);
        assertThat(store.rename(owner, folderId, FolderName.parse("New"))).isEmpty();

        ResultSet rs = folderRow(folderId, "New", 1);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(folderId), eq(owner))).thenAnswer(inv -> {
            RowMapper<StoredFolder> mapper = inv.getArgument(1);
            return List.of(mapper.mapRow(rs, 0));
        });
        assertThat(store.rename(owner, folderId, FolderName.parse("New")))
                .contains(new StoredFolder(folderId, "New", 1, NOW));
    }

    @Test
    void deleteUnlinksConversationsAndDeletesFolder() {
        when(jdbc.update(anyString(), eq(folderId), eq(owner))).thenReturn(2, 1, 0, 0);

        assertThat(store.delete(owner, folderId)).isTrue();
        assertThat(store.delete(owner, folderId)).isFalse();
        verify(jdbc, org.mockito.Mockito.times(4)).update(anyString(), eq(folderId), eq(owner));
    }

    @Test
    @SuppressWarnings("unchecked")
    void moveHandlesMoveToFolderMoveToNullMissingFolderAndMissingConversation() throws Exception {
        ResultSet movedToFolder = conversationRow(folderId);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversationId), eq(owner), eq(folderId), eq(owner)))
                .thenAnswer(inv -> {
                    RowMapper<StoredConversation> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(movedToFolder, 0));
                });

        MoveResult okFolder = store.move(owner, conversationId, folderId);
        assertThat(okFolder.missing()).isEqualTo(Missing.NONE);
        assertThat(okFolder.conversation().folderId()).isEqualTo(folderId);

        ResultSet movedToRoot = conversationRow(null);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversationId), eq(owner)))
                .thenAnswer(inv -> {
                    RowMapper<StoredConversation> mapper = inv.getArgument(1);
                    return List.of(mapper.mapRow(movedToRoot, 0));
                });

        MoveResult okRoot = store.move(owner, conversationId, null);
        assertThat(okRoot.missing()).isEqualTo(Missing.NONE);
        assertThat(okRoot.conversation().folderId()).isNull();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversationId), eq(owner), eq(folderId), eq(owner)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversationId), eq(owner)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE);

        assertThat(store.move(owner, conversationId, folderId)).isEqualTo(new MoveResult(null, Missing.FOLDER));
        assertThat(store.move(owner, conversationId, folderId)).isEqualTo(new MoveResult(null, Missing.CONVERSATION));

        when(jdbc.query(anyString(), any(RowMapper.class), eq(conversationId), eq(owner))).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(conversationId), eq(owner)))
                .thenReturn(Boolean.TRUE);
        assertThat(store.move(owner, conversationId, null)).isEqualTo(new MoveResult(null, Missing.CONVERSATION));
    }
}
