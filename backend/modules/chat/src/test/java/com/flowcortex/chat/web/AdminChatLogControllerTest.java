package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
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
import com.flowcortex.chat.web.AdminChatLogController.LogView;
import com.flowcortex.chat.web.AdminChatLogController.ReadRequest;
import com.flowcortex.chat.web.AdminChatLogController.SearchRequest;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.AdminReadAudit;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AdminChatLogControllerTest {

    private static final UUID ADMIN = UUID.randomUUID();
    private static final UUID MEMBER = UUID.randomUUID();
    private static final UUID ID = UUID.randomUUID();
    private static final UUID READ = UUID.randomUUID();
    private static final String REASON = "Ticket 1234 about a wrong answer";

    private final ChatLogSwitch logSwitch = mock(ChatLogSwitch.class);
    private final ConversationLog log = mock(ConversationLog.class);
    private final AdminReadAudit audit = mock(AdminReadAudit.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AdminPermissions permissions = mock(AdminPermissions.class);
    private final Jwt jwt = mock(Jwt.class);
    private final AdminChatLogController controller = new AdminChatLogController(logSwitch, log, audit, users,
            new MemberEmails(users, permissions), JsonMapper.builder().build());

    @BeforeEach
    void aConversationAnAdminMayRead() {
        when(logSwitch.enabled()).thenReturn(true);
        when(jwt.getSubject()).thenReturn(ADMIN.toString());
        when(log.conversation(ID)).thenReturn(
                Optional.of(new LoggedConversation(ID, MEMBER, Instant.EPOCH, Instant.EPOCH, 0)));
        when(log.open(ADMIN, ID)).thenReturn(Optional.of(new ConversationLog.OpenRead(READ, "Title")));
        when(log.page(eq(READ), eq(ADMIN), eq(ID), anyInt(), anyInt()))
                .thenReturn(Optional.of(new ConversationLog.Page(List.of(), 50)));
    }

    private static ReadRequest because(String reason) {
        return new ReadRequest(reason);
    }

    @Test
    void theReadIsRecordedWithWhoWhoseWhichAndWhyBeforeAnyMessageIsLoaded() {
        LogView read = controller.read(jwt, ID, because("  " + REASON + "  "), new MockHttpServletRequest()).getBody();

        ArgumentCaptor<JsonNode> summary = ArgumentCaptor.forClass(JsonNode.class);
        InOrder order = inOrder(audit, log);
        order.verify(audit).recordOrRefuse(eq(ADMIN), eq("chat_conversation.read"), eq("chat_conversation"),
                eq(ID.toString()), eq(null), summary.capture(), any(), any());
        order.verify(log).open(ADMIN, ID);
        order.verify(log).page(READ, ADMIN, ID, 0, 50);
        assertThat(read.readId()).isEqualTo(READ);
        assertThat(read.nextAfter()).isEqualTo(50);
        assertThat(summary.getValue().path("memberId").asString()).isEqualTo(MEMBER.toString());
        assertThat(summary.getValue().path("reason").asString()).isEqualTo(REASON);
    }

    @Test
    void whenTheAuditRowCannotBeWrittenNoMessageIsLoaded() {
        doThrow(new IllegalStateException("audit")).when(audit)
                .recordOrRefuse(any(), any(), any(), any(), any(), any(), any(), any());

        assertThatThrownBy(() -> controller.read(jwt, ID, because(REASON), new MockHttpServletRequest()))
                .isInstanceOf(IllegalStateException.class);

        verify(log, never()).open(any(), any());
        verify(log, never()).page(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    void aLaterPageWithoutAnOpenReadIsRefusedAndWithOneWritesNoSecondRow() {
        UUID unknown = UUID.randomUUID();
        when(log.page(unknown, ADMIN, ID, 50, 50)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.readOn(jwt, ID, unknown, 50)).isInstanceOfSatisfying(
                ChatProblemException.class, refused -> assertThat(refused.code()).isEqualTo("chat-log-read-ended"));
        assertThat(controller.readOn(jwt, ID, READ, 50).getBody().nextAfter()).isEqualTo(50);
        verifyNoInteractions(audit);
    }

    @Test
    void aShortBlankOrOverlongReasonIsRefusedUnrecorded() {
        for (String reason : List.of("", "         too s", "x".repeat(501))) {
            assertThatThrownBy(() -> controller.read(jwt, ID, because(reason), new MockHttpServletRequest()))
                    .isInstanceOfSatisfying(ChatProblemException.class,
                            refused -> assertThat(refused.fieldErrors()).containsKey("reason"));
        }
        verifyNoInteractions(audit, log);
    }

    @Test
    void whileTheSwitchIsOffNothingIsSearchedOrRead() {
        when(logSwitch.enabled()).thenReturn(false);

        assertThatThrownBy(() -> controller.read(jwt, ID, because(REASON), new MockHttpServletRequest()))
                .isInstanceOfSatisfying(ChatProblemException.class,
                        refused -> assertThat(refused.code()).isEqualTo("chat-log-disabled"));
        assertThatThrownBy(() -> controller.readOn(jwt, ID, READ, 0)).isInstanceOf(ChatProblemException.class);
        assertThatThrownBy(() -> controller.find(jwt, new SearchRequest(MEMBER.toString(), null, null)))
                .isInstanceOf(ChatProblemException.class);
        verifyNoInteractions(audit, log, users);
    }

    @Test
    void anUnknownEmailFindsNothing() {
        when(users.findIdByEmail("nobody@example.com")).thenReturn(Optional.empty());

        assertThat(controller.find(jwt, new SearchRequest(" nobody@example.com ", null, null)).items()).isEmpty();

        verifyNoInteractions(log);
    }

    @Test
    void aReaderWithoutTheIdentityKeySeesOnlyTheMaskedEmailInTheSearchAndTheRead() {
        doThrow(new AccessDeniedException("missing")).when(permissions)
                .require(ADMIN, Permission.USER_ACCOUNT_VIEW_PII);
        when(users.findIdByEmail("lan@example.com")).thenReturn(Optional.of(MEMBER));
        when(users.findMaskedEmailsByIds(List.of(MEMBER))).thenReturn(Map.of(MEMBER, "l***@example.com"));
        when(users.findEmailsByIds(any())).thenReturn(Map.of(MEMBER, "lan@example.com"));
        when(log.find(eq(MEMBER), anyInt(), anyLong())).thenReturn(
                List.of(new LoggedConversation(ID, MEMBER, Instant.EPOCH, Instant.EPOCH, 0)));

        assertThat(controller.find(jwt, new SearchRequest("lan@example.com", null, null)).items().getFirst()
                .memberEmail()).isEqualTo("l***@example.com");
        assertThat(controller.read(jwt, ID, because(REASON), new MockHttpServletRequest()).getBody().conversation()
                .memberEmail()).isEqualTo("l***@example.com");
        verify(users, never()).findEmailsByIds(any());
    }
}
