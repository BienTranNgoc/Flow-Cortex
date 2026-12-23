package com.flowcortex.connector.application.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorConnection;
import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.ConnectorTokens;
import com.flowcortex.connector.api.TelegramDelivery;
import com.flowcortex.connector.api.TelegramMedia;
import com.flowcortex.connector.api.TelegramMedia.Kind;
import com.flowcortex.connector.api.TelegramMessage;
import com.flowcortex.connector.api.TelegramMessage.ParseMode;
import com.flowcortex.connector.application.ConnectorAccess;
import com.flowcortex.connector.application.ConnectorAccess.Granted;
import com.flowcortex.connector.application.telegram.TelegramBotApi.Reply;
import com.flowcortex.connector.application.telegram.TelegramRules.Chat;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TelegramConnectorServiceTest {

    private static final String TOKEN = "123456789:AAEabcdefghijklmnopqrstuvwxyz0123456";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    private final ConnectorAccess access = mock(ConnectorAccess.class);
    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final TelegramBotApi api = mock(TelegramBotApi.class);
    private final TelegramProperties properties = new TelegramProperties(true, null, null, null);
    private final TelegramConnectorService service = new TelegramConnectorService(access, credentials, api, properties);
    private final UUID member = UUID.randomUUID();

    private Granted granted(Map<String, Object> metadata, String token) {
        ConnectorConnection connection = new ConnectorConnection("telegram", List.of(), metadata, null, true, true,
                null, NOW, NOW);
        return new Granted(connection, token == null ? null : new ConnectorTokens(token, null, null, List.of()));
    }

    private static Map<String, Object> metadata(String botUsername, Object botId, Long defaultChatId, List<Chat> chats) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("botUsername", botUsername);
        map.put("botId", botId);
        map.put("defaultChatId", defaultChatId);
        map.put("chats", TelegramRules.chatMaps(chats));
        return map;
    }

    @Test
    void connectValidatesTokenDiscoversChatsAndStoresConnection() {
        when(api.getMe(TOKEN)).thenReturn(new Reply(true, 0, null, null, Map.of("id", 99L, "username", "nodi_bot")));
        when(api.getUpdates(TOKEN)).thenReturn(new Reply(true, 0, null, null, List.of(
                Map.of("message", Map.of("chat", Map.of("id", 42L, "title", "Ops", "type", "group"))))));

        TelegramConnection result = service.connect(member, "  " + TOKEN + "  ");

        verify(access).requireMember(member, true);
        verify(credentials).connect(eq(member), eq("telegram"),
                eq(new ConnectorTokens(TOKEN, null, null, List.of())), any());
        assertThat(result).isEqualTo(new TelegramConnection("telegram", "nodi_bot", 99L, "awaiting_chat",
                List.of(new Chat(42L, "Ops", "group")), null, true));
    }

    @Test
    void connectStoresEmptyChatsWhenDiscoveryFailsOrReturnsNotOk() {
        when(api.getMe(TOKEN)).thenReturn(new Reply(true, 0, null, null, Map.of("id", 99, "username", "nodi_bot")));
        when(api.getUpdates(TOKEN)).thenReturn(new Reply(false, 400, "bad", null, null));

        assertThat(service.connect(member, TOKEN).chats()).isEmpty();

        when(api.getUpdates(TOKEN)).thenThrow(ConnectorException.of(Reason.UPSTREAM_UNAVAILABLE));
        assertThat(service.connect(member, TOKEN).chats()).isEmpty();
    }

    @Test
    void connectRejectsBadFormatRejectedTokenOrUnexpectedGetMePayload() {
        assertThatThrownBy(() -> service.connect(member, "bad"))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.INVALID_INPUT);
                    assertThat(ex.detail().code()).isEqualTo("connector.telegram.tokenFormat");
                });
        verifyNoInteractions(api);

        when(api.getMe(TOKEN)).thenReturn(new Reply(false, 401, "Unauthorized", null, null));
        assertThatThrownBy(() -> service.connect(member, TOKEN))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.INVALID_INPUT);
                    assertThat(ex.detail().code()).isEqualTo("connector.telegram.tokenInvalid");
                });

        for (Reply bad : List.of(
                new Reply(false, 400, "err", null, null),
                new Reply(true, 0, null, null, "not-a-map"),
                new Reply(true, 0, null, null, Map.of("id", "not-num", "username", "u")),
                new Reply(true, 0, null, null, Map.of("id", 1L, "username", 123)))) {
            when(api.getMe(TOKEN)).thenReturn(bad);
            assertThatThrownBy(() -> service.connect(member, TOKEN))
                    .isInstanceOfSatisfying(ConnectorException.class,
                            ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));
        }
    }

    @Test
    void readProjectsMetadataWithAndWithoutDefaultChat() {
        List<Chat> chats = List.of(new Chat(42L, "Ops", "group"));
        when(access.manage(member, "telegram", true, false))
                .thenReturn(granted(metadata("nodi_bot", 77L, 42L, chats), null));

        TelegramConnection connected = service.read(member);
        assertThat(connected).isEqualTo(new TelegramConnection("telegram", "nodi_bot", 77L, "connected", chats, 42L, true));

        when(access.manage(member, "telegram", true, false)).thenReturn(granted(Map.of(), null));
        TelegramConnection empty = service.read(member);
        assertThat(empty).isEqualTo(new TelegramConnection("telegram", null, 0L, "awaiting_chat", List.of(), null, true));
    }

    @Test
    void refreshChatsSupportsManualChatDiscoveryAndErrorPaths() {
        List<Chat> stored = List.of(new Chat(1L, "Old", "private"));
        when(access.use(member, "telegram", true)).thenReturn(granted(metadata("b", 1L, null, stored), TOKEN));
        when(credentials.mergeMetadata(eq(member), eq("telegram"), any(), isNull())).thenReturn(true);

        TelegramChatList manual = service.refreshChats(member, 2L, "Team", "group");
        assertThat(manual.chats()).containsExactly(new Chat(1L, "Old", "private"), new Chat(2L, "Team", "group"));

        when(api.getUpdates(TOKEN)).thenReturn(new Reply(true, 0, null, null, List.of(
                Map.of("message", Map.of("chat", Map.of("id", 3L, "title", "News", "type", "channel"))))));
        TelegramChatList discovered = service.refreshChats(member, null, null, null);
        assertThat(discovered.chats()).containsExactly(new Chat(1L, "Old", "private"), new Chat(3L, "News", "channel"));

        when(api.getUpdates(TOKEN)).thenReturn(new Reply(false, 400, "err", null, null));
        assertThat(service.refreshChats(member, null, null, null).chats()).containsExactly(new Chat(1L, "Old", "private"));

        when(api.getUpdates(TOKEN)).thenReturn(new Reply(false, 401, "Unauthorized", null, null));
        assertThatThrownBy(() -> service.refreshChats(member, null, null, null))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.INVALID_INPUT);
                    assertThat(ex.detail().code()).isEqualTo("connector.telegram.tokenInvalid");
                });

        when(credentials.mergeMetadata(eq(member), eq("telegram"), any(), isNull())).thenReturn(false);
        assertThatThrownBy(() -> service.refreshChats(member, 2L, "Team", "group"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_CONNECTED));
    }

    @Test
    void setDefaultChatRequiresStoredChatAndConditionalStoreSuccess() {
        List<Chat> stored = List.of(new Chat(42L, "Ops", "group"));
        when(access.manage(member, "telegram", true, false))
                .thenReturn(granted(metadata("b", 1L, null, stored), null));
        when(credentials.mergeMetadata(member, "telegram", Map.of("defaultChatId", 42L),
                Map.of("chats", List.of(Map.of("id", 42L))))).thenReturn(true);

        assertThat(service.setDefaultChat(member, 42L)).isEqualTo(new TelegramDefaultChat("connected", 42L));

        assertThatThrownBy(() -> service.setDefaultChat(member, 999L))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.INVALID_INPUT);
                    assertThat(ex.detail().code()).isEqualTo("connector.telegram.chatNotFound");
                });

        when(credentials.mergeMetadata(member, "telegram", Map.of("defaultChatId", 42L),
                Map.of("chats", List.of(Map.of("id", 42L))))).thenReturn(false);
        assertThatThrownBy(() -> service.setDefaultChat(member, 42L))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.detail().code()).isEqualTo("connector.telegram.chatNotFound"));
    }

    @Test
    void healthReportsValidRejectedAndUpstreamFailures() {
        when(access.manage(member, "telegram", true, true))
                .thenReturn(granted(metadata("stored_bot", 1L, null, List.of()), TOKEN));

        when(api.getMe(TOKEN)).thenReturn(new Reply(true, 0, null, null, Map.of("username", "live_bot")));
        assertThat(service.health(member)).isEqualTo(new TelegramHealth(true, "telegram", "live_bot", null));

        when(api.getMe(TOKEN)).thenReturn(new Reply(true, 0, null, null, Map.of()));
        assertThat(service.health(member)).isEqualTo(new TelegramHealth(true, "telegram", "stored_bot", null));

        when(api.getMe(TOKEN)).thenReturn(new Reply(true, 0, null, null, "not-map"));
        assertThat(service.health(member)).isEqualTo(new TelegramHealth(true, "telegram", "stored_bot", null));

        when(api.getMe(TOKEN)).thenReturn(new Reply(false, 401, "Unauthorized", null, null));
        assertThat(service.health(member)).isEqualTo(new TelegramHealth(false, "telegram", null, "tokenInvalid"));

        when(api.getMe(TOKEN)).thenReturn(new Reply(false, 400, "Bad", null, null));
        assertThatThrownBy(() -> service.health(member))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE));
    }

    @Test
    void sendPostsTextAndAllMediaKindsAndMapsDelivery() {
        List<Chat> chats = List.of(new Chat(42L, "Ops", "group"));
        when(access.use(member, "telegram", true)).thenReturn(granted(metadata("b", 1L, 42L, chats), TOKEN));
        when(api.send(eq(TOKEN), anyString(), any())).thenReturn(new Reply(true, 0, null, null, Map.of("message_id", 555)));

        TelegramDelivery textDelivery = service.send(member,
                new TelegramMessage(null, "Hello", null, ParseMode.MARKDOWN_V2));
        assertThat(textDelivery).isEqualTo(new TelegramDelivery(555L, "Ops (42)"));

        service.send(member, new TelegramMessage(77L, "Look", new TelegramMedia(Kind.PHOTO, " https://ex.com/a.jpg "),
                ParseMode.MARKDOWN));
        service.send(member, new TelegramMessage(77L, "   ", new TelegramMedia(Kind.VIDEO, "https://ex.com/v.mp4"), null));
        service.send(member, new TelegramMessage(77L, null, new TelegramMedia(Kind.DOCUMENT, "https://ex.com/d.pdf"), null));

        ArgumentCaptor<String> methodCaptor = ArgumentCaptor.forClass(String.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> bodyCaptor = ArgumentCaptor.forClass(Map.class);
        verify(api, org.mockito.Mockito.times(4)).send(eq(TOKEN), methodCaptor.capture(), bodyCaptor.capture());

        assertThat(methodCaptor.getAllValues()).containsExactly("sendMessage", "sendPhoto", "sendVideo", "sendDocument");
        assertThat(bodyCaptor.getAllValues().get(0)).containsEntry("chat_id", 42L).containsEntry("text", "Hello")
                .containsEntry("parse_mode", "MarkdownV2");
        assertThat(bodyCaptor.getAllValues().get(1)).containsEntry("photo", "https://ex.com/a.jpg")
                .containsEntry("caption", "Look").containsEntry("parse_mode", "Markdown");
        assertThat(bodyCaptor.getAllValues().get(2)).containsEntry("video", "https://ex.com/v.mp4")
                .doesNotContainKey("caption").containsEntry("parse_mode", "HTML");
        assertThat(bodyCaptor.getAllValues().get(3)).containsEntry("document", "https://ex.com/d.pdf")
                .doesNotContainKey("caption");
    }

    @Test
    void sendUploadsAFileGivenAsBytesInsteadOfAnAddress() {
        when(access.use(member, "telegram", true)).thenReturn(granted(metadata("b", 1L, 42L, List.of()), TOKEN));
        when(api.upload(any(), any(), any(), any(), any()))
                .thenReturn(new Reply(true, 0, null, null, Map.of("message_id", 9)));
        TelegramMedia sheet = TelegramMedia.ofUpload(Kind.DOCUMENT, "a.xlsx", "application/x", new byte[] {1});

        TelegramDelivery sent = service.send(member, new TelegramMessage(null, "Report", sheet, null));

        verify(api).upload(TOKEN, "sendDocument", Map.of("chat_id", 42L, "caption", "Report", "parse_mode", "HTML"),
                "document", sheet.upload());
        assertThat(sent.providerMessageId()).isEqualTo(9L);
    }

    @Test
    void readinessNeedsADefaultChatAndCallsNobody() {
        when(access.use(member, "telegram", true)).thenReturn(granted(metadata("b", 1L, null, List.of()), TOKEN));

        assertThatThrownBy(() -> service.requireReady(member)).isInstanceOfSatisfying(ConnectorException.class,
                ex -> assertThat(ex.detail().code()).isEqualTo("connector.telegram.noChat"));

        org.mockito.Mockito.verifyNoInteractions(api);
    }

    @Test
    void sendHandlesInvalidMediaKindRefusalAndMissingMessageId() {
        when(access.use(member, "telegram", true)).thenReturn(granted(metadata("b", 1L, 42L, List.of()), TOKEN));

        assertThatThrownBy(() -> service.send(member,
                new TelegramMessage(null, "cap", new TelegramMedia(null, "https://ex.com/a.jpg"), null)))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.detail().code()).isEqualTo("connector.telegram.mediaUrlInvalid"));

        when(api.send(eq(TOKEN), eq("sendMessage"), any()))
                .thenReturn(new Reply(false, 403, "Forbidden: bot was blocked by the user", null, null));
        assertThatThrownBy(() -> service.send(member, new TelegramMessage(null, "hi", null, null)))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.REFUSED);
                    assertThat(ex.providerReason()).isEqualTo("recipientBlocked");
                });

        when(api.send(eq(TOKEN), eq("sendMessage"), any())).thenReturn(new Reply(true, 0, null, null, "not-a-map"));
        assertThatThrownBy(() -> service.send(member, new TelegramMessage(null, "hi", null, null)))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE);
                    assertThat(ex.retryable()).isFalse();
                });

        when(api.send(eq(TOKEN), eq("sendMessage"), any())).thenReturn(new Reply(true, 0, null, null, Map.of()));
        assertThatThrownBy(() -> service.send(member, new TelegramMessage(null, "hi", null, null)))
                .isInstanceOfSatisfying(ConnectorException.class, ex -> {
                    assertThat(ex.reason()).isEqualTo(Reason.UPSTREAM_UNAVAILABLE);
                    assertThat(ex.retryable()).isFalse();
                });
    }
}
