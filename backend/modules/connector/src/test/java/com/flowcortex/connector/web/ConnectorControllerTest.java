package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.application.ConnectorDirectory.Entry;
import com.flowcortex.connector.application.ConnectorListing.Item;
import com.flowcortex.connector.application.ConnectorOverviewService;
import com.flowcortex.connector.application.google.GoogleConnectorService;
import com.flowcortex.connector.web.ConnectorController.UsageRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class ConnectorControllerTest {

    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final ConnectorOverviewService overview = mock(ConnectorOverviewService.class);
    private final GoogleConnectorService google = mock(GoogleConnectorService.class);
    private final ConnectorMember member = mock(ConnectorMember.class);
    private final ConnectorController controller = new ConnectorController(credentials, overview, google, member);

    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void directoryListAndSetUsageDelegateToOverview() {
        when(member.id(jwt)).thenReturn(memberId);
        List<Entry> entries = List.of(new Entry("google", "Google", "oauth2", "available"));
        Item item = new Item("google", "google", "connected", "u@example.com", true, Instant.EPOCH, Instant.EPOCH);
        when(overview.directory()).thenReturn(entries);
        when(overview.list(memberId)).thenReturn(List.of(item));
        when(overview.setUsage(memberId, "google", false)).thenReturn(item);

        assertThat(controller.listConnectorDirectory(jwt)).isEqualTo(entries);
        assertThat(controller.listConnectors(jwt)).containsExactly(item);
        assertThat(controller.setConnectorUsage(jwt, "google", new UsageRequest(false))).isEqualTo(item);
    }

    @Test
    void disconnectRevokesGoogleAndReturnsNoContentOrNotConnected() {
        when(member.id(jwt)).thenReturn(memberId);
        when(credentials.disconnect(memberId, "google")).thenReturn(true);
        when(credentials.disconnect(memberId, "telegram")).thenReturn(true);

        ResponseEntity<Void> googleResp = controller.disconnect(jwt, "google");
        assertThat(googleResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(google).revokeBeforeDisconnect(memberId);

        ResponseEntity<Void> telegramResp = controller.disconnect(jwt, "telegram");
        assertThat(telegramResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(google, never()).revokeBeforeDisconnect(UUID.randomUUID());

        when(credentials.disconnect(memberId, "notion")).thenReturn(false);
        assertThatThrownBy(() -> controller.disconnect(jwt, "notion"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_CONNECTED));

        assertThatThrownBy(() -> controller.disconnect(jwt, "BadProvider!"))
                .isInstanceOfSatisfying(ConnectorException.class,
                        ex -> assertThat(ex.reason()).isEqualTo(Reason.NOT_CONNECTED));
    }
}
