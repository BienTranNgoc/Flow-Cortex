package com.flowcortex.connector.application.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorConnection;
import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.ConnectorTokens;
import com.flowcortex.connector.application.ConnectorAccess;
import com.flowcortex.connector.application.ConnectorAccess.Granted;
import com.flowcortex.connector.application.slack.SlackWebhookApi.Reply;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class SlackConnectorServiceTest {

    private static final String WEBHOOK = "https://hooks.slack.com/services/T0AAA/B0BBB/abcDEF123456";

    private final ConnectorAccess access = mock(ConnectorAccess.class);
    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final SlackWebhookApi api = mock(SlackWebhookApi.class);
    private final SlackConnectorService service = new SlackConnectorService(access, credentials, api,
            new SlackProperties(true, null));
    private final UUID member = UUID.randomUUID();

    private void stored(String webhook) {
        when(access.use(member, "slack", true)).thenReturn(new Granted(new ConnectorConnection("slack", List.of(),
                Map.of("label", "Ops"), null, true, true, null, Instant.EPOCH, Instant.EPOCH),
                new ConnectorTokens(webhook, null, null, List.of())));
    }

    @Test
    void connectStoresTheAddressAsTheCredentialAndAnswersWithoutIt() {
        SlackConnectorService.SlackConnection connection = service.connect(member, " " + WEBHOOK + " ", " #ops\n ");

        verify(access).requireMember(member, true);
        verify(credentials).connect(member, "slack", new ConnectorTokens(WEBHOOK, null, null, List.of()),
                Map.of("label", "#ops"));
        assertThat(connection.toString()).contains("#ops").doesNotContain("hooks.slack.com");
        verifyNoInteractions(api);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "http://hooks.slack.com/services/T0/B0/x", "https://hooks.slack.com.evil.test/services/T0/B0/x",
            "https://evil.test/services/T0/B0/x", "https://hooks.slack.com:8443/services/T0/B0/x",
            "https://user@hooks.slack.com/services/T0/B0/x", "https://hooks.slack.com/services/T0/B0/x?next=1",
            "https://hooks.slack.com/services/T0/B0/../x", "https://hooks.slack.com/services/T0/B0/x\nhttps://evil.test"})
    void connectRefusesAnyOtherAddress(String address) {
        assertThatThrownBy(() -> service.connect(member, address, null)).isInstanceOfSatisfying(
                ConnectorException.class, ex -> assertThat(ex.detail().code()).isEqualTo("connector.slack.webhookInvalid"));

        verify(credentials, never()).connect(any(), any(), any(), any());
    }

    @Test
    void sendPostsPlainTextWithSlackMarkupEscaped() {
        stored(WEBHOOK);
        when(api.post(any(), any())).thenReturn(new Reply(200, null));

        service.send(member, "<!channel> *A* & <https://evil.test|click>");

        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.captor();
        verify(api).post(eq(URI.create(WEBHOOK)), payload.capture());
        assertThat(payload.getValue()).containsEntry("mrkdwn", false).containsEntry("unfurl_links", false)
                .containsEntry("text", "&lt;!channel&gt; *A* &amp; &lt;https://evil.test|click&gt;");
    }

    @Test
    void aStoredAddressThatIsNotSlacksIsNeverCalled() {
        stored("https://evil.test/services/T0/B0/x");

        assertThatThrownBy(() -> service.send(member, "hi")).isInstanceOfSatisfying(ConnectorException.class,
                ex -> assertThat(ex.reason()).isEqualTo(Reason.CREDENTIAL_UNREADABLE));

        verifyNoInteractions(api);
    }

    @ParameterizedTest
    @CsvSource({"302,REFUSED,false,rejected", "400,REFUSED,false,rejected", "404,REFUSED,false,webhookGone",
            "410,REFUSED,false,webhookGone", "429,RATE_LIMITED,true,rateLimited", "500,UPSTREAM_UNAVAILABLE,false,"})
    void aRefusalSaysWhetherTheMessageMayHaveBeenPosted(int status, Reason reason, boolean retryable, String provider) {
        stored(WEBHOOK);
        when(api.post(any(), any())).thenReturn(new Reply(status, Duration.ofSeconds(7)));

        assertThatThrownBy(() -> service.send(member, "hi")).isInstanceOfSatisfying(ConnectorException.class, ex -> {
            assertThat(ex.reason()).isEqualTo(reason);
            assertThat(ex.retryable()).isEqualTo(retryable);
            assertThat(ex.providerReason()).isEqualTo(provider);
        });
    }

    @Test
    void blankAndOverlongTextIsRefusedBeforeSlackIsCalled() {
        stored(WEBHOOK);

        assertThatThrownBy(() -> service.send(member, " ")).isInstanceOf(ConnectorException.class);
        assertThatThrownBy(() -> service.send(member, "x".repeat(4_001))).isInstanceOf(ConnectorException.class);

        verifyNoInteractions(api);
    }

    @Test
    void requireReadyPassesOnTheGatesRefusalAndCallsNobody() {
        doThrow(ConnectorException.of(Reason.NOT_CONNECTED)).when(access).use(member, "slack", true);

        assertThatThrownBy(() -> service.requireReady(member)).isInstanceOf(ConnectorException.class);

        verifyNoInteractions(api);
    }
}
