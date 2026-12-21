package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.application.telegram.TelegramChatList;
import com.flowcortex.connector.application.telegram.TelegramConnection;
import com.flowcortex.connector.application.telegram.TelegramConnectorService;
import com.flowcortex.connector.application.telegram.TelegramDefaultChat;
import com.flowcortex.connector.application.telegram.TelegramHealth;
import com.flowcortex.connector.web.TelegramConnectorController.TelegramConnectRequest;
import com.flowcortex.connector.web.TelegramConnectorController.TelegramDefaultChatRequest;
import com.flowcortex.connector.web.TelegramConnectorController.TelegramRefreshChatsRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class TelegramConnectorControllerTest {

    private final TelegramConnectorService telegram = mock(TelegramConnectorService.class);
    private final ConnectorMember member = mock(ConnectorMember.class);
    private final TelegramConnectorController controller = new TelegramConnectorController(telegram, member);
    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void allEndpointsDelegateToTelegramServiceAndRedactConnectRequestToString() {
        when(member.id(jwt)).thenReturn(memberId);
        TelegramConnection conn = new TelegramConnection("telegram", "bot", 1L, "awaiting_chat", List.of(), null, true);
        TelegramChatList chats = new TelegramChatList(List.of());
        TelegramDefaultChat def = new TelegramDefaultChat("connected", 42L);
        TelegramHealth health = new TelegramHealth(true, "telegram", "bot", null);

        when(telegram.read(memberId)).thenReturn(conn);
        when(telegram.connect(memberId, "123:secret")).thenReturn(conn);
        when(telegram.refreshChats(memberId, null, null, null)).thenReturn(chats);
        when(telegram.refreshChats(memberId, 42L, "Ops", "group")).thenReturn(chats);
        when(telegram.setDefaultChat(memberId, 42L)).thenReturn(def);
        when(telegram.health(memberId)).thenReturn(health);

        TelegramConnectRequest connectReq = new TelegramConnectRequest("123:secret");
        assertThat(connectReq.toString()).isEqualTo("TelegramConnectRequest[]");
        assertThat(controller.read(jwt)).isEqualTo(conn);
        assertThat(controller.connect(jwt, connectReq)).isEqualTo(conn);
        assertThat(controller.refreshChats(jwt, null)).isEqualTo(chats);
        assertThat(controller.refreshChats(jwt, new TelegramRefreshChatsRequest(42L, "Ops", "group"))).isEqualTo(chats);
        assertThat(controller.setDefaultChat(jwt, new TelegramDefaultChatRequest(42L))).isEqualTo(def);
        assertThat(controller.health(jwt)).isEqualTo(health);
    }
}
