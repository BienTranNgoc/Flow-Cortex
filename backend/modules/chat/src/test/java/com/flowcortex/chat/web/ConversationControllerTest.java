package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.config.ChatSwitch;
import com.flowcortex.chat.conversation.ConversationQuery;
import com.flowcortex.chat.conversation.ConversationStore;
import com.flowcortex.chat.conversation.ConversationStore.ConversationPage;
import com.flowcortex.chat.conversation.ConversationStore.GroupCounts;
import com.flowcortex.chat.conversation.ConversationStore.ListedConversation;
import com.flowcortex.chat.conversation.ConversationStore.StoredConversation;
import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.conversation.ListCursor;
import com.flowcortex.chat.conversation.ListCursor.Sort;
import com.flowcortex.chat.turn.TurnService;
import com.flowcortex.chat.turn.TurnService.CreatedConversation;
import com.flowcortex.chat.turn.TurnService.Started;
import com.flowcortex.chat.web.ConversationController.ConversationCounts;
import com.flowcortex.chat.web.ConversationController.ConversationList;
import com.flowcortex.chat.web.ConversationController.ConversationView;
import com.flowcortex.chat.web.ConversationController.CreateRequest;
import com.flowcortex.chat.web.ConversationController.CreatedView;
import com.flowcortex.chat.web.ConversationController.FirstMessage;
import com.flowcortex.chat.web.ConversationController.MessageView;
import com.flowcortex.chat.web.ConversationController.PinRequest;
import com.flowcortex.chat.web.ConversationController.TitleRequest;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class ConversationControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final ConversationStore store = mock(ConversationStore.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final TurnService turns = mock(TurnService.class);
    private final ChatSwitch chatSwitch = mock(ChatSwitch.class);
    private final MessageViews views = new MessageViews(JsonMapper.builder().build());
    private final ConversationController controller = new ConversationController(
            store, caller, turns, chatSwitch, views);

    private final UUID owner = UUID.randomUUID();
    private final UUID convId = UUID.randomUUID();
    private final UUID folderId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
    }

    private StoredConversation stored() {
        return new StoredConversation(convId, "My chat", NOW, NOW, true, folderId);
    }

    @Test
    void listMapsItemsNextCursorAndChatEnabled() {
        ListedConversation row = new ListedConversation(stored(), "hi", true);
        ListCursor next = new ListCursor(Sort.NEWEST, NOW, convId);
        when(store.list(eq(owner), any(ConversationQuery.class)))
                .thenReturn(new ConversationPage(List.of(row), next))
                .thenReturn(new ConversationPage(List.of(), null));
        when(chatSwitch.available()).thenReturn(true, false);

        ConversationList first = controller.list(jwt, "10", null, "newest", null, null, null);
        assertThat(first.items()).hasSize(1);
        assertThat(first.items().getFirst().id()).isEqualTo(convId);
        assertThat(first.items().getFirst().preview()).isEqualTo("hi");
        assertThat(first.items().getFirst().previewTruncated()).isTrue();
        assertThat(first.nextCursor()).isEqualTo(next.encode());
        assertThat(first.chatEnabled()).isTrue();

        ConversationList second = controller.list(jwt, null, null, null, null, null, null);
        assertThat(second.items()).isEmpty();
        assertThat(second.nextCursor()).isNull();
        assertThat(second.chatEnabled()).isFalse();
    }

    @Test
    void countsReturnsGroupCountsAndValidatesBoundaries() {
        Instant week = Instant.parse("2026-11-24T00:00:00Z");
        Instant today = Instant.parse("2026-12-01T00:00:00Z");
        when(store.counts(eq(owner), any(), any(), eq(today), eq(week)))
                .thenReturn(new GroupCounts(9, 1, 2, 3, 3));

        ConversationCounts ok = controller.counts(jwt, "hi", "none", today.toString(), week.toString());
        assertThat(ok).isEqualTo(new ConversationCounts(9, 1, 2, 3, 3));

        assertThatThrownBy(() -> controller.counts(jwt, null, null, null, "not-a-date"))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.fieldErrors()).containsKeys("todayStart", "weekStart");
                });

        assertThatThrownBy(() -> controller.counts(jwt, null, null, week.toString(), today.toString()))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.fieldErrors()).containsOnlyKeys("weekStart");
                });
    }

    @Test
    void pinValidatesFlagAndHandlesNotFound() {
        assertThatThrownBy(() -> controller.pin(jwt, convId, new PinRequest(null)))
                .isInstanceOfSatisfying(ChatProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.fieldErrors()).containsOnlyKeys("pinned");
                });

        when(store.setPinned(owner, convId, true)).thenReturn(Optional.of(stored()), Optional.empty());
        ConversationView pinned = controller.pin(jwt, convId, new PinRequest(true));
        assertThat(pinned.id()).isEqualTo(convId);
        assertThat(pinned.pinned()).isTrue();

        assertThatThrownBy(() -> controller.pin(jwt, convId, new PinRequest(true)))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-conversation-not-found"));
    }

    @Test
    void createHandlesExplicitTitleBlankTitleAndNullBody() {
        UUID userMsgId = UUID.randomUUID();
        UUID assistantId = UUID.randomUUID();
        StoredMessage userMsg = new StoredMessage(userMsgId, 1, "user", "text", "hi", "{\"a\":1}", "done", NOW);
        when(turns.create(eq(owner), eq("Custom"), eq("k1"), eq("hi"), eq(List.of()), eq("en")))
                .thenReturn(new CreatedConversation(stored(), new Started(userMsg, assistantId)));

        CreatedView view = controller.create(jwt,
                new CreateRequest("  Custom  ", new FirstMessage("hi", null)), "k1", Locale.ENGLISH);
        assertThat(view.id()).isEqualTo(convId);
        assertThat(view.assistantMessageId()).isEqualTo(assistantId);
        assertThat(view.userMessage().id()).isEqualTo(userMsgId);

        Attachment att = new Attachment(UUID.randomUUID(), "a.png");
        when(turns.create(eq(owner), isNull(), eq("k2"), eq("hi"), eq(List.of(att)), eq("vi")))
                .thenReturn(new CreatedConversation(stored(), new Started(userMsg, assistantId)));
        CreatedView blankTitle = controller.create(jwt,
                new CreateRequest("   ", new FirstMessage("hi", List.of(att))), "k2", Locale.forLanguageTag("vi"));
        assertThat(blankTitle.id()).isEqualTo(convId);

        when(turns.create(eq(owner), isNull(), eq("k3"), eq("hi"), eq(List.of()), eq("en")))
                .thenReturn(new CreatedConversation(stored(), new Started(userMsg, assistantId)));
        controller.create(jwt, new CreateRequest(null, new FirstMessage("hi", null)), "k3", Locale.ENGLISH);

        assertThatThrownBy(() -> controller.create(jwt, null, "k4", Locale.ENGLISH))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> controller.create(jwt, new CreateRequest("t", null), "k5", Locale.ENGLISH))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST));

        String tooLong = "a".repeat(ConversationController.MAX_TITLE_CHARS + 1);
        assertThatThrownBy(() -> controller.create(jwt,
                new CreateRequest(tooLong, new FirstMessage("hi", null)), "k6", Locale.ENGLISH))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.fieldErrors()).containsOnlyKeys("title"));
    }

    @Test
    void renameValidatesTitleAndHandlesMissingConversation() {
        assertThatThrownBy(() -> controller.rename(jwt, convId, new TitleRequest(null)))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.fieldErrors()).containsOnlyKeys("title"));

        assertThatThrownBy(() -> controller.rename(jwt, convId, new TitleRequest("   ")))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.fieldErrors()).containsOnlyKeys("title"));

        when(store.rename(owner, convId, "New title")).thenReturn(Optional.of(stored()), Optional.empty());
        assertThat(controller.rename(jwt, convId, new TitleRequest(" New title ")).id()).isEqualTo(convId);

        assertThatThrownBy(() -> controller.rename(jwt, convId, new TitleRequest("New title")))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-conversation-not-found"));
    }

    @Test
    void deleteAndMessagesHandleOwnedAndMissingConversations() {
        when(store.delete(owner, convId)).thenReturn(true, false);
        controller.delete(jwt, convId);
        verify(store).delete(owner, convId);

        assertThatThrownBy(() -> controller.delete(jwt, convId))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-conversation-not-found"));

        StoredMessage msg = new StoredMessage(UUID.randomUUID(), 1, "user", "text", "hello", null, "done", NOW);
        when(store.messages(owner, convId)).thenReturn(Optional.of(List.of(msg)), Optional.empty());

        List<MessageView> list = controller.messages(jwt, convId);
        assertThat(list).hasSize(1);
        assertThat(list.getFirst().body()).isEqualTo("hello");

        assertThatThrownBy(() -> controller.messages(jwt, convId))
                .isInstanceOfSatisfying(ChatProblemException.class, e ->
                        assertThat(e.code()).isEqualTo("chat-conversation-not-found"));
    }
}
