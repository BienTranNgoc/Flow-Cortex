package com.flowcortex.connector.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.application.google.GoogleConnectorService;
import com.flowcortex.connector.application.google.GoogleConnectorService.AuthorizeStart;
import com.flowcortex.connector.application.google.GoogleConnectorService.GoogleConnection;
import com.flowcortex.connector.application.google.GoogleConnectorService.GoogleHealth;
import com.flowcortex.connector.application.google.GoogleProperties;
import com.flowcortex.connector.web.GoogleConnectorController.GoogleAuthorizeResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class GoogleConnectorControllerTest {

    private final GoogleConnectorService google = mock(GoogleConnectorService.class);
    private final GoogleProperties properties = new GoogleProperties(true, "cid", "csec",
            "https://app.example/callback", "/settings/integrations", null, null, null, null, null);
    private final ConnectorMember member = mock(ConnectorMember.class);
    private final GoogleConnectorController controller = new GoogleConnectorController(google, properties, member);
    private final UUID memberId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @Test
    void authorizeSetsSealedFlowCookieAndNoStoreHeader() {
        when(member.id(jwt)).thenReturn(memberId);
        when(google.authorize(memberId)).thenReturn(new AuthorizeStart("https://accounts.google.com/auth", "sealed-1"));

        ResponseEntity<GoogleAuthorizeResponse> response = controller.googleAuthorize(jwt);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .contains("connector_google_flow=sealed-1", "HttpOnly", "Secure", "SameSite=Lax",
                        "Path=/api/v1/connectors/google/callback");
        assertThat(response.getBody()).isEqualTo(new GoogleAuthorizeResponse("https://accounts.google.com/auth"));
    }

    @Test
    void callbackRedirectsToReturnPathAndClearsCookie() {
        when(google.callback("sealed-1", "st", "cd", null)).thenReturn("connected");

        ResponseEntity<Void> response = controller.googleCallback("sealed-1", "st", "cd", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION))
                .isEqualTo("/settings/integrations?connector=google&result=connected");
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .contains("connector_google_flow=", "Max-Age=0");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void readAndHealthDelegateToService() {
        when(member.id(jwt)).thenReturn(memberId);
        GoogleConnection conn = new GoogleConnection("google", "u@example.com", List.of("s1"), List.of(),
                Instant.EPOCH, true);
        GoogleHealth health = new GoogleHealth(true, "u@example.com", null);
        when(google.read(memberId)).thenReturn(conn);
        when(google.health(memberId)).thenReturn(health);

        assertThat(controller.googleRead(jwt)).isEqualTo(conn);
        assertThat(controller.googleHealth(jwt)).isEqualTo(health);
    }
}
