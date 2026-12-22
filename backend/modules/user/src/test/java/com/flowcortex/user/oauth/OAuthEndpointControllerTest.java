package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.user.application.RateLimit;
import com.flowcortex.user.oauth.ClientCredentials.Credentials;
import com.flowcortex.user.oauth.McpOAuthService.ExchangeRequest;
import com.flowcortex.user.oauth.OAuthClientService.Registered;
import com.flowcortex.user.oauth.OAuthEndpointController.Metadata;
import com.flowcortex.user.oauth.OAuthEndpointController.Registration;
import com.flowcortex.user.oauth.OAuthEndpointController.TokenResponse;
import com.flowcortex.user.oauth.OAuthErrorAdvice.ErrorBody;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

class OAuthEndpointControllerTest {

    private final McpOAuthProperties properties = new McpOAuthProperties(
            true, true, "https://app.example.com",
            new RateLimit(10, Duration.ofMinutes(1)),
            new RateLimit(10, Duration.ofMinutes(1)),
            Duration.ofHours(1));
    private final RateLimiters rateLimiters = mock(RateLimiters.class);
    private final RateLimiter registerLimiter = mock(RateLimiter.class);
    private final RateLimiter tokenLimiter = mock(RateLimiter.class);
    private final OAuthClientService clients = mock(OAuthClientService.class);
    private final McpOAuthService service = mock(McpOAuthService.class);
    private OAuthEndpointController controller;

    private final Instant now = Instant.parse("2026-03-01T10:00:00Z");
    private final OAuthClient client = new OAuthClient("mcp_1", "hash", "Claude",
            List.of("http://127.0.0.1/cb"), OAuthClient.AUTH_POST, now);

    @BeforeEach
    void setUp() {
        when(rateLimiters.named(OAuthRateLimits.REGISTER_IP)).thenReturn(registerLimiter);
        when(rateLimiters.named(OAuthRateLimits.TOKEN_IP)).thenReturn(tokenLimiter);
        when(registerLimiter.tryAcquire(any())).thenReturn(Optional.empty());
        when(tokenLimiter.tryAcquire(any())).thenReturn(Optional.empty());
        controller = new OAuthEndpointController(properties, rateLimiters, clients, service);
    }

    @Test
    void metadataReturnsServerEndpoints() {
        Metadata meta = controller.metadata();
        assertThat(meta.issuer()).isEqualTo("https://app.example.com");
        assertThat(meta.tokenEndpoint()).isEqualTo("https://app.example.com/api/v1/oauth/token");
    }

    @Test
    void registerValidatesAndReturnsCreatedClient() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/oauth/register");
        req.setContentType(MediaType.APPLICATION_JSON_VALUE);
        req.setContent("""
                {"client_name":"Claude","redirect_uris":["http://127.0.0.1/cb"],"token_endpoint_auth_method":"client_secret_post"}
                """.getBytes(StandardCharsets.UTF_8));
        when(clients.register(any())).thenReturn(new Registered(client, "raw-secret"));

        ResponseEntity<Registration> res = controller.register(req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(res.getBody().clientId()).isEqualTo("mcp_1");
        assertThat(res.getBody().clientSecret()).isEqualTo("raw-secret");
    }

    @Test
    void registerRejectsBadMediaTypeEmptyOversizedInvalidJsonAndRateLimit() {
        MockHttpServletRequest noType = new MockHttpServletRequest();
        assertThatThrownBy(() -> controller.register(noType)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest badType = new MockHttpServletRequest();
        badType.setContentType("not/a/media/type");
        assertThatThrownBy(() -> controller.register(badType)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest empty = new MockHttpServletRequest();
        empty.setContentType(MediaType.APPLICATION_JSON_VALUE);
        empty.setContent(new byte[0]);
        assertThatThrownBy(() -> controller.register(empty)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest invalidJson = new MockHttpServletRequest();
        invalidJson.setContentType(MediaType.APPLICATION_JSON_VALUE);
        invalidJson.setContent("{bad".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller.register(invalidJson)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest badRules = new MockHttpServletRequest();
        badRules.setContentType(MediaType.APPLICATION_JSON_VALUE);
        badRules.setContent("{\"client_name\":\"\"}".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller.register(badRules)).isInstanceOf(OAuthException.class);

        when(registerLimiter.tryAcquire(any())).thenReturn(Optional.of(Duration.ofMillis(1200)));
        assertThatThrownBy(() -> controller.register(badRules))
                .isInstanceOf(OAuthException.class)
                .satisfies(ex -> assertThat(((OAuthException) ex).retryAfterSeconds()).isEqualTo(2L));
    }

    @Test
    void tokenExchangesCodeAndHandlesErrors() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/oauth/token");
        req.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        req.addParameter("grant_type", "authorization_code");
        req.addParameter("code", "c1");
        req.addParameter("code_verifier", "v1");
        req.addParameter("redirect_uri", "http://127.0.0.1/cb");
        req.addParameter("client_id", "mcp_1");
        req.addParameter("client_secret", "sec");
        when(clients.authenticate(new Credentials("mcp_1", "sec", false)))
                .thenReturn(Optional.of(client));
        when(service.exchange(eq(client), eq(new ExchangeRequest("c1", "v1", "http://127.0.0.1/cb")), any()))
                .thenReturn(new ExchangeResult.Granted("pat_1", 3600, "mcp"));

        ResponseEntity<TokenResponse> res = controller.token(req);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().accessToken()).isEqualTo("pat_1");

        when(service.exchange(eq(client), any(), any())).thenReturn(new ExchangeResult.Denied("invalid_grant"));
        assertThatThrownBy(() -> controller.token(req)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest missingGrant = new MockHttpServletRequest();
        missingGrant.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        assertThatThrownBy(() -> controller.token(missingGrant)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest badGrant = new MockHttpServletRequest();
        badGrant.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        badGrant.addParameter("grant_type", "client_credentials");
        assertThatThrownBy(() -> controller.token(badGrant)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest repeated = new MockHttpServletRequest();
        repeated.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        repeated.addParameter("grant_type", new String[] {"authorization_code", "authorization_code"});
        assertThatThrownBy(() -> controller.token(repeated)).isInstanceOf(OAuthException.class);

        MockHttpServletRequest wrongMedia = new MockHttpServletRequest();
        wrongMedia.setContentType(MediaType.APPLICATION_JSON_VALUE);
        assertThatThrownBy(() -> controller.token(wrongMedia)).isInstanceOf(OAuthException.class);
    }

    @Test
    void revokeAuthenticatesWithBasicAndDelegatesToService() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/oauth/revoke");
        req.setContentType(MediaType.APPLICATION_FORM_URLENCODED_VALUE);
        String basic = Base64.getEncoder().encodeToString("mcp_1:sec".getBytes(StandardCharsets.UTF_8));
        req.addHeader(HttpHeaders.AUTHORIZATION, "Basic " + basic);
        req.addParameter("token", "pat_1");
        when(clients.authenticate(new Credentials("mcp_1", "sec", true)))
                .thenReturn(Optional.of(client));

        ResponseEntity<Map<String, Object>> res = controller.revoke(req);

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(service).revoke(client, "pat_1");

        when(clients.authenticate(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.revoke(req))
                .isInstanceOf(OAuthException.class)
                .satisfies(ex -> assertThat(((OAuthException) ex).basicChallenge()).isTrue());
    }

    @Test
    void errorAdviceFormatsOAuthJsonHeaders() {
        OAuthErrorAdvice advice = new OAuthErrorAdvice();

        ResponseEntity<ErrorBody> basic = advice.handle(OAuthException.invalidClient(true));
        assertThat(basic.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(basic.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Basic realm=\"oauth\"");

        ResponseEntity<ErrorBody> throttled = advice.handle(OAuthException.throttled(5));
        assertThat(throttled.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(throttled.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("5");
    }
}
