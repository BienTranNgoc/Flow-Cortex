package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.support.assistant.AssistantController.AskRequest;
import com.flowcortex.support.assistant.AssistantService.AssistantReply;
import com.flowcortex.support.assistant.AssistantService.ConversationView;
import com.flowcortex.support.assistant.AssistantService.QuotaView;
import com.flowcortex.support.assistant.AssistantService.ReplyMessage;
import com.flowcortex.support.web.SupportCaller;
import com.flowcortex.support.web.SupportProblemException;
import com.flowcortex.user.api.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class AssistantControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final AssistantService assistant = mock(AssistantService.class);
    private final SupportCaller caller = mock(SupportCaller.class);
    private final GuestKeys guestKeys = mock(GuestKeys.class);
    private final AssistantController controller = new AssistantController(assistant, caller, guestKeys);

    @Test
    void memberAskAndLatestDelegateToAssistantService() {
        UUID memberId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(caller.require(jwt)).thenReturn(
                new CurrentUser(memberId, memberId, "m@example.com", "M", "MEMBER", "ACTIVE", true, false));
        Asker.Member member = new Asker.Member(memberId);
        AssistantReply reply = new AssistantReply(convId,
                new ReplyMessage("assistant", "ok", "answered", List.of(), null), new QuotaView(9, NOW));
        ConversationView view = new ConversationView(convId, List.of());

        when(assistant.ask(member, convId, "hi", Locale.ENGLISH)).thenReturn(reply);
        when(assistant.latest(member, Locale.ENGLISH)).thenReturn(Optional.of(view), Optional.empty());

        assertThat(controller.ask(jwt, new AskRequest(convId, "hi"), Locale.ENGLISH)).isSameAs(reply);
        assertThat(controller.latest(jwt, Locale.ENGLISH)).isSameAs(view);
        assertThatThrownBy(() -> controller.latest(jwt, Locale.ENGLISH))
                .isInstanceOfSatisfying(SupportProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("conversation-not-found"));
    }

    @Test
    void guestAskAndLatestValidateSessionAndCheckConfiguration() {
        String session = UUID.randomUUID().toString();
        UUID convId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        Asker.Guest guest = new Asker.Guest("sh", "nh");
        AssistantReply reply = new AssistantReply(convId,
                new ReplyMessage("assistant", "ok", "answered", List.of(), null), new QuotaView(5, NOW));
        ConversationView view = new ConversationView(convId, List.of());

        when(guestKeys.guest(session, "127.0.0.1")).thenReturn(guest);
        when(guestKeys.configured()).thenReturn(false, true, true);
        when(assistant.ask(guest, null, "hello", Locale.ENGLISH)).thenReturn(reply);
        when(assistant.latest(guest, Locale.ENGLISH)).thenReturn(Optional.of(view), Optional.empty());

        assertThat(controller.guestAsk(session, request, new AskRequest(null, "hello"), Locale.ENGLISH))
                .isSameAs(reply);

        assertThatThrownBy(() -> controller.guestLatest(session, request, Locale.ENGLISH))
                .isInstanceOfSatisfying(SupportProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("conversation-not-found"));
        assertThat(controller.guestLatest(session, request, Locale.ENGLISH)).isSameAs(view);
        assertThatThrownBy(() -> controller.guestLatest(session, request, Locale.ENGLISH))
                .isInstanceOfSatisfying(SupportProblemException.class,
                        e -> assertThat(e.code()).isEqualTo("conversation-not-found"));
    }

    @Test
    void validSessionAcceptsOnlyUuidV4() {
        UUID v4 = UUID.randomUUID();
        assertThat(AssistantController.validSession(v4.toString().toUpperCase(Locale.ROOT))).isEqualTo(v4.toString());

        for (String invalid : List.of("short", "zzzzzzzz-zzzz-4zzz-8zzz-zzzzzzzzzzzz",
                "00000000-0000-1000-8000-000000000000", "00000000-0000-4000-0000-000000000000")) {
            assertThatThrownBy(() -> AssistantController.validSession(invalid))
                    .isInstanceOfSatisfying(SupportProblemException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.code()).isEqualTo("validation-failed");
                    });
        }
        assertThatThrownBy(() -> AssistantController.validSession(null))
                .isInstanceOf(SupportProblemException.class);
    }
}
