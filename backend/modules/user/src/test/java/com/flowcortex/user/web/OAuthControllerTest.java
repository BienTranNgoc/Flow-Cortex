package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.api.AuthService;
import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.api.OAuthFailure;
import com.flowcortex.user.api.OAuthLoginException;
import com.flowcortex.user.api.SessionOutcome;
import com.flowcortex.user.application.GoogleOAuthClient;
import com.flowcortex.user.application.GoogleOAuthProperties;
import com.flowcortex.user.application.OAuthFlowCookieCodec;
import com.flowcortex.user.application.OAuthFlowState;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OAuthControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    private GoogleOAuthProperties properties;
    private GoogleOAuthClient googleClient;
    private OAuthFlowCookieCodec flowCodec;
    private AuthService authService;
    private RefreshCookieSupport cookieSupport;
    private OAuthController controller;

    @BeforeEach
    void setUp() {
        properties = new GoogleOAuthProperties("cid", "secret", "https://app/cb", Duration.ofMinutes(10), null, null);
        googleClient = mock(GoogleOAuthClient.class);
        flowCodec = mock(OAuthFlowCookieCodec.class);
        authService = mock(AuthService.class);
        cookieSupport = mock(RefreshCookieSupport.class);
        controller = new OAuthController(properties, googleClient, flowCodec, authService, cookieSupport,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void authorizeRejectsWhenUnconfiguredAndRedirectsWhenConfigured() {
        MockHttpServletResponse res = new MockHttpServletResponse();
        when(googleClient.isConfigured()).thenReturn(false);
        assertThatThrownBy(() -> controller.authorize(false, "/home", res))
                .isInstanceOf(LocalizedStatusException.class);

        when(googleClient.isConfigured()).thenReturn(true);
        when(flowCodec.seal(any(OAuthFlowState.class))).thenReturn("sealed-flow");
        when(googleClient.buildAuthorizeUrl(any(OAuthFlowState.class))).thenReturn("https://accounts.google.com/auth");

        controller.authorize(true, "/home", res);
        assertThat(res.getStatus()).isEqualTo(HttpStatus.FOUND.value());
        assertThat(res.getHeader(HttpHeaders.LOCATION)).isEqualTo("https://accounts.google.com/auth");
        assertThat(res.getHeader(HttpHeaders.SET_COOKIE)).contains("oauth_flow=sealed-flow");
    }

    @Test
    void callbackHandlesInvalidStateAndGoogleErrorsAndBlankCode() {
        MockHttpServletRequest noCookies = new MockHttpServletRequest();
        noCookies.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse res1 = new MockHttpServletResponse();
        controller.callback("c", "s", null, noCookies, res1);
        assertThat(res1.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=invalid_state");
        verify(authService).recordOAuthFailure(OAuthFailure.INVALID_STATE, "10.0.0.1", null);

        OAuthFlowState state = new OAuthFlowState("expected-state", "verifier", "nonce", "/app?a=1+2", true,
                NOW.plusSeconds(60));
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "UA");
        req.setCookies(new Cookie("other", "x"), new Cookie(OAuthController.FLOW_COOKIE, "raw"));
        when(flowCodec.open("raw")).thenReturn(Optional.of(state));

        MockHttpServletResponse mismatchRes = new MockHttpServletResponse();
        controller.callback("c", null, null, req, mismatchRes);
        assertThat(mismatchRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=invalid_state");

        MockHttpServletResponse deniedRes = new MockHttpServletResponse();
        controller.callback("c", "expected-state", "access_denied", req, deniedRes);
        assertThat(deniedRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=cancelled");

        MockHttpServletResponse errRes = new MockHttpServletResponse();
        controller.callback("c", "expected-state", "server_error", req, errRes);
        assertThat(errRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=failed");

        MockHttpServletResponse nullCodeRes = new MockHttpServletResponse();
        controller.callback(null, "expected-state", null, req, nullCodeRes);
        assertThat(nullCodeRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=failed");

        MockHttpServletResponse blankCodeRes = new MockHttpServletResponse();
        controller.callback("  ", "expected-state", null, req, blankCodeRes);
        assertThat(blankCodeRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=failed");
    }

    @Test
    void callbackHandlesChallengedOpenedOAuthLoginExceptionAndUnexpectedError() {
        OAuthFlowState state = new OAuthFlowState("st", "verifier", "nonce", "/app?x=a+b", true,
                NOW.plusSeconds(60));
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.2");
        req.addHeader(HttpHeaders.USER_AGENT, "UA");
        req.setCookies(new Cookie(OAuthController.FLOW_COOKIE, "raw"));
        when(flowCodec.open("raw")).thenReturn(Optional.of(state));

        SessionOutcome.Challenged challenged = new SessionOutcome.Challenged("ch", Duration.ofMinutes(5));
        when(authService.loginWithGoogle("code", "verifier", "nonce", true, "10.0.0.2", "UA"))
                .thenReturn(challenged);
        MockHttpServletResponse chRes = new MockHttpServletResponse();
        controller.callback("code", "st", null, req, chRes);
        verify(cookieSupport).attachChallengeCookie(req, chRes, challenged);
        assertThat(chRes.getHeader(HttpHeaders.LOCATION)).startsWith("/login/totp?return_to=").contains("%2B");

        AuthSession session = new AuthSession("acc", 600, "ref", NOW.plusSeconds(3600), true);
        when(authService.loginWithGoogle("code", "verifier", "nonce", true, "10.0.0.2", "UA"))
                .thenReturn(new SessionOutcome.Opened(session));
        MockHttpServletResponse okRes = new MockHttpServletResponse();
        controller.callback("code", "st", null, req, okRes);
        verify(cookieSupport).attachRefreshCookie(req, okRes, session);
        assertThat(okRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/app?x=a+b");

        when(authService.loginWithGoogle("code", "verifier", "nonce", true, "10.0.0.2", "UA"))
                .thenThrow(new OAuthLoginException(OAuthFailure.LINK_REQUIRED));
        MockHttpServletResponse linkRes = new MockHttpServletResponse();
        controller.callback("code", "st", null, req, linkRes);
        assertThat(linkRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=link_required");

        doThrow(new RuntimeException("boom")).when(authService)
                .loginWithGoogle("code", "verifier", "nonce", true, "10.0.0.2", "UA");
        MockHttpServletResponse failRes = new MockHttpServletResponse();
        controller.callback("code", "st", null, req, failRes);
        assertThat(failRes.getHeader(HttpHeaders.LOCATION)).isEqualTo("/login?oauth_error=failed");
    }
}
