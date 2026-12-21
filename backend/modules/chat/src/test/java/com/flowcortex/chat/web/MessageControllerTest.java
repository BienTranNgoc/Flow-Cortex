package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.conversation.ConversationStore.StoredMessage;
import com.flowcortex.chat.turn.TurnService;
import com.flowcortex.chat.turn.TurnService.Started;
import com.flowcortex.chat.web.ConversationController.MessageView;
import com.flowcortex.chat.web.MessageController.SendRequest;
import com.flowcortex.chat.web.MessageController.SentView;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.json.JsonMapper;

class MessageControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final TurnService turns = mock(TurnService.class);
    private final ChatCaller caller = mock(ChatCaller.class);
    private final MessageViews views = new MessageViews(JsonMapper.builder().build());
    private final MessageController controller = new MessageController(turns, caller, views);

    private final UUID owner = UUID.randomUUID();
    private final UUID convId = UUID.randomUUID();
    private final UUID msgId = UUID.randomUUID();
    private final UUID assistantId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(owner);
        when(caller.require(jwt)).thenReturn(user);
    }

    @Test
    void sendStopAndRetryDelegateToTurnService() {
        StoredMessage stored = new StoredMessage(msgId, 1, "user", "text", "hi", "{\"k\":1}", "done", NOW);
        when(turns.send(owner, convId, "k1", "hi", List.of(), "en")).thenReturn(new Started(stored, assistantId));

        SentView sent = controller.send(jwt, convId, "k1", new SendRequest("hi", null), Locale.ENGLISH);
        assertThat(sent.assistantMessageId()).isEqualTo(assistantId);
        assertThat(sent.userMessage().payload().path("k").asInt()).isEqualTo(1);

        controller.stop(jwt, convId, msgId);
        verify(turns).stop(owner, convId, msgId);

        when(turns.retry(owner, convId, msgId, "k2", "vi")).thenReturn(new Started(stored, assistantId));
        SentView retried = controller.retry(jwt, convId, msgId, "k2", Locale.forLanguageTag("vi"));
        assertThat(retried.assistantMessageId()).isEqualTo(assistantId);
    }

    @Test
    void messageViewsHandlesNullValidAndInvalidJsonPayloads() {
        StoredMessage noPayload = new StoredMessage(msgId, 1, "user", "text", "hi", null, "done", NOW);
        MessageView nullView = views.view(noPayload);
        assertThat(nullView.payload()).isNull();

        StoredMessage badPayload = new StoredMessage(msgId, 1, "user", "text", "hi", "{not-json", "done", NOW);
        assertThatThrownBy(() -> views.view(badPayload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not JSON");
    }
}
