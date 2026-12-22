package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatLogSwitch;
import com.flowcortex.chat.conversation.ConversationLog;
import com.flowcortex.chat.conversation.ConversationLog.LoggedConversation;
import com.flowcortex.user.api.AdminReadAudit;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AdminChatLogControllerTest {

    private static final UUID ADMIN = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final String REASON = "Ticket 1234 about a wrong answer";

    private final ChatLogSwitch logSwitch = mock(ChatLogSwitch.class);
    private final ConversationLog log = mock(ConversationLog.class);
    private final AdminReadAudit audit = mock(AdminReadAudit.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final Jwt jwt = mock(Jwt.class);
    private final AdminChatLogController controller = new AdminChatLogController(logSwitch, log, audit, users,
            JsonMapper.builder().build());

    @BeforeEach
    void aConversationAnAdminMayRead() {
        when(logSwitch.enabled()).thenReturn(true);
        when(jwt.getSubject()).thenReturn(ADMIN.toString());
        when(log.conversation(ID)).thenReturn(
                Optional.of(new LoggedConversation(ID, MEMBER, Instant.EPOCH, Instant.EPOCH, 0)));
        when(log.thread(ID)).thenReturn(Optional.of(new ConversationLog.Thread("Title", List.of())));
    }

    @Test
    void theReadIsRecordedWithWhoWhoseWhichAndWhyBeforeAnyMessageIsLoaded() {
        controller.read(jwt, ID, "  " + REASON + "  ", new MockHttpServletRequest());

        ArgumentCaptor<JsonNode> summary = ArgumentCaptor.forClass(JsonNode.class);
        InOrder order = inOrder(audit, log);
        order.verify(audit).recordOrRefuse(eq(ADMIN), eq("chat_conversation.read"), eq("chat_conversation"),
                eq(ID.toString()), eq(null), summary.capture(), any(), any());
        order.verify(log).thread(ID);
        assertThat(summary.getValue().path("memberId").asString()).isEqualTo(MEMBER.toString());
        assertThat(summary.getValue().path("reason").asString()).isEqualTo(REASON);
    }

    @Test
    void whenTheAuditRowCannotBeWrittenNoMessageIsLoaded() {
        doThrow(new IllegalStateException("audit")).when(audit)
                .recordOrRefuse(any(), any(), any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> controller.read(jwt, ID, REASON, new MockHttpServletRequest()))
                .isInstanceOf(IllegalStateException.class);

        verify(log, never()).thread(any());
    }

    @Test
    void aShortBlankOrOverlongReasonIsRefusedUnrecorded() {
        for (String reason : List.of("", "         too s", "x".repeat(501))) {
            assertThatThrownBy(() -> controller.read(jwt, ID, reason, new MockHttpServletRequest()))
                    .isInstanceOfSatisfying(ChatProblemException.class,
                            refused -> assertThat(refused.fieldErrors()).containsKey("reason"));
        }
        verifyNoInteractions(audit, log);
    }

    @Test
    void whileTheSwitchIsOffNothingIsSearchedOrRead() {
        when(logSwitch.enabled()).thenReturn(false);

        assertThatThrownBy(() -> controller.read(jwt, ID, REASON, new MockHttpServletRequest()))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        refused -> assertThat(refused.code()).isEqualTo("chat-log-disabled"));
        assertThatThrownBy(() -> controller.find(MEMBER.toString(), 0, 20)).isInstanceOf(ChatProblemException.class);
        verifyNoInteractions(audit, log, users);
    }

    @Test
    void anUnknownEmailFindsNothing() {
        when(users.findIdByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThat(controller.find(" nobody@example.com ", 0, 20).items()).isEmpty();

        verifyNoInteractions(log);
    }
}
