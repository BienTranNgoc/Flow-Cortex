package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatHistoryProperties;
import com.flowcortex.chat.conversation.ConversationStore.StoredConversation;
import com.flowcortex.chat.folder.FolderName;
import com.flowcortex.chat.folder.FolderStore;
import com.flowcortex.chat.folder.FolderStore.Missing;
import com.flowcortex.chat.folder.FolderStore.MoveResult;
import com.flowcortex.chat.folder.FolderStore.StoredFolder;
import com.flowcortex.chat.web.ChatFolderController.FolderList;
import com.flowcortex.chat.web.ChatFolderController.FolderView;
import com.flowcortex.chat.web.ChatFolderController.MoveRequest;
import com.flowcortex.chat.web.ChatFolderController.NameRequest;
import com.flowcortex.chat.web.ConversationController.ConversationView;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

class ChatFolderControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final FolderStore store = mock(FolderStore.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final ChatFolderController controller = new ChatFolderController(
            store, caller, new ChatHistoryProperties(10));

    private final UUID owner = UUID.randomUUID();
    private final UUID folderId = UUID.randomUUID();
    private final UUID convId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
    }

    @Test
    void listCreateRenameDeleteAndMoveCoverAllOutcomes() {
        StoredFolder folder = new StoredFolder(folderId, "Work", 2, NOW);
        when(store.list(owner)).thenReturn(List.of(folder));
        FolderList list = controller.list(jwt);
        assertThat(list.items()).containsExactly(new FolderView(folderId, "Work", 2, NOW));

        when(store.create(eq(owner), any(FolderName.class), eq(10)))
                .thenReturn(Optional.of(folder), Optional.empty());
        assertThat(controller.create(jwt, new NameRequest("Work")).id()).isEqualTo(folderId);
        assertThatThrownBy(() -> controller.create(jwt, new NameRequest("Work")))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("chat-folder-limit");
                });

        when(store.rename(eq(owner), eq(folderId), any(FolderName.class)))
                .thenReturn(Optional.of(folder), Optional.empty());
        assertThat(controller.rename(jwt, folderId, new NameRequest("Work")).name()).isEqualTo("Work");
        assertThatThrownBy(() -> controller.rename(jwt, folderId, new NameRequest("Work")))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-folder-not-found"));

        when(store.delete(owner, folderId)).thenReturn(true, false);
        controller.delete(jwt, folderId);
        assertThatThrownBy(() -> controller.delete(jwt, folderId))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-folder-not-found"));

        StoredConversation conv = new StoredConversation(convId, "Chat", NOW, NOW, false, folderId);
        when(store.move(owner, convId, folderId)).thenReturn(
                new MoveResult(conv, Missing.NONE),
                new MoveResult(null, Missing.CONVERSATION),
                new MoveResult(null, Missing.FOLDER));

        ConversationView moved = controller.move(jwt, convId, new MoveRequest(folderId));
        assertThat(moved.folderId()).isEqualTo(folderId);

        assertThatThrownBy(() -> controller.move(jwt, convId, new MoveRequest(folderId)))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-conversation-not-found"));

        assertThatThrownBy(() -> controller.move(jwt, convId, new MoveRequest(folderId)))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-folder-not-found"));
    }
}
