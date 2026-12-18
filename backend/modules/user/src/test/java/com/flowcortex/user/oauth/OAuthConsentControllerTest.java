package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.oauth.AuthorizationRequestCheck.Params;
import com.flowcortex.user.oauth.McpOAuthService.CheckView;
import com.flowcortex.user.oauth.OAuthConsentController.CheckResponse;
import com.flowcortex.user.oauth.OAuthConsentController.GrantRequest;
import com.flowcortex.user.oauth.OAuthConsentController.GrantResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;

class OAuthConsentControllerTest {

    private final McpOAuthService service = mock(McpOAuthService.class);
    private final OAuthConsentController controller = new OAuthConsentController(service);
    private final UUID userId = UUID.randomUUID();

    @Test
    void checkDelegatesWithMfaClaim() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).claim("mfa", true).build();
        Params params = new Params("code", "mcp_1", "http://127.0.0.1/cb", "ch", "S256", "mcp", "st", null);
        when(service.check(userId, params, true))
                .thenReturn(new CheckView("mcp_1", "Claude", "http://127.0.0.1/cb", "mcp", true, null));

        CheckResponse res = controller.check(jwt, "code", "mcp_1", "http://127.0.0.1/cb", "ch", "S256", "mcp", "st", null);

        assertThat(res.clientId()).isEqualTo("mcp_1");
        assertThat(res.eligible()).isTrue();
    }

    @Test
    void grantTruncatesLongUserAgentAndHandlesNull() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        GrantRequest body = new GrantRequest("code", "mcp_1", "http://127.0.0.1/cb", "ch", "S256", "mcp", "st", null, "p");
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getRemoteAddr()).thenReturn("10.0.0.1");
        when(req.getHeader(HttpHeaders.USER_AGENT)).thenReturn("X".repeat(600));
        when(service.grant(userId, body.toParams(), "p", "10.0.0.1", "X".repeat(512), false))
                .thenReturn("http://127.0.0.1/cb?code=1");

        GrantResponse res = controller.grant(jwt, body, req);
        assertThat(res.redirectTo()).isEqualTo("http://127.0.0.1/cb?code=1");

        when(req.getHeader(HttpHeaders.USER_AGENT)).thenReturn(null);
        when(service.grant(userId, body.toParams(), "p", "10.0.0.1", null, false))
                .thenReturn("http://127.0.0.1/cb?code=2");
        assertThat(controller.grant(jwt, body, req).redirectTo()).isEqualTo("http://127.0.0.1/cb?code=2");
    }
}
