package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.AuthService;
import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.application.JwtClaims;
import com.flowcortex.user.totp.TotpProblems.ChallengeInvalid;
import com.flowcortex.user.totp.TotpService;
import com.flowcortex.user.web.TotpController.StepUpProofRequest;
import com.flowcortex.user.web.TotpController.TotpCodeRequest;
import com.flowcortex.user.web.TotpController.TotpEnableRequest;
import com.flowcortex.user.web.TotpController.TotpEnableResponse;
import com.flowcortex.user.web.TotpController.TotpRecoveryCodesResponse;
import com.flowcortex.user.web.TotpController.TotpSetupResponse;
import com.flowcortex.user.web.TotpController.TotpSignInResponse;
import com.flowcortex.user.web.TotpController.TotpStatusResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;

class TotpControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    private TotpService totp;
    private AuthService authService;
    private RefreshCookieSupport cookieSupport;
    private TotpController controller;
    private UUID userId;
    private Jwt jwt;

    @BeforeEach
    void setUp() {
        totp = mock(TotpService.class);
        authService = mock(AuthService.class);
        cookieSupport = mock(RefreshCookieSupport.class);
        controller = new TotpController(totp, authService, cookieSupport);
        userId = UUID.randomUUID();
        jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).claim(JwtClaims.MFA, true)
                .build();
    }

    @Test
    void statusSetupEnableDisableAndRegenerate() {
        when(totp.status(userId)).thenReturn(new TotpService.Status(true, false, true, 8, null));
        TotpStatusResponse status = controller.status(jwt);
        assertThat(status.enabled()).isTrue();
        assertThat(status.verified()).isTrue();
        assertThat(status.recoveryCodesLeft()).isEqualTo(8);

        when(totp.setup(userId, "proof")).thenReturn(new TotpService.Setup("SECRET", "otpauth://...", "data:image"));
        ResponseEntity<TotpSetupResponse> setup = controller.setup(jwt, new StepUpProofRequest("proof"));
        assertThat(setup.getHeaders().getCacheControl()).isEqualTo(CacheControl.noStore().getHeaderValue());
        assertThat(setup.getBody().secret()).isEqualTo("SECRET");

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "UA");
        MockHttpServletResponse res = new MockHttpServletResponse();
        AuthSession session = new AuthSession("acc", 600, "ref", NOW.plusSeconds(3600), false);
        when(cookieSupport.readRefreshCookie(req)).thenReturn("old-ref");
        when(totp.enable(userId, "123456", "proof2", "10.0.0.1", "UA", "old-ref"))
                .thenReturn(new TotpService.EnableResult(List.of("CODE1"), session));

        ResponseEntity<TotpEnableResponse> enabled = controller.enable(jwt,
                new TotpEnableRequest("123456", "proof2"), req, res);
        assertThat(enabled.getHeaders().getCacheControl()).isEqualTo(CacheControl.noStore().getHeaderValue());
        assertThat(enabled.getBody().recoveryCodes()).containsExactly("CODE1");
        verify(cookieSupport).attachRefreshCookie(req, res, session);

        ResponseEntity<Void> disabled = controller.disable(jwt, new TotpCodeRequest("123456"), req);
        assertThat(disabled.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(totp).disable(userId, "123456", "10.0.0.1", "UA");

        when(totp.regenerate(userId, "123456", "10.0.0.1", "UA")).thenReturn(List.of("NEW1"));
        ResponseEntity<TotpRecoveryCodesResponse> regenerated = controller.regenerate(jwt,
                new TotpCodeRequest("123456"), req);
        assertThat(regenerated.getHeaders().getCacheControl()).isEqualTo(CacheControl.noStore().getHeaderValue());
        assertThat(regenerated.getBody().recoveryCodes()).containsExactly("NEW1");
    }

    @Test
    void completeSignInHandlesMissingBlankInvalidAndSuccess() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.2");
        req.addHeader(HttpHeaders.USER_AGENT, "UA");
        MockHttpServletResponse res = new MockHttpServletResponse();

        when(cookieSupport.readChallengeCookie(req)).thenReturn(null);
        assertThatThrownBy(() -> controller.completeSignIn(new TotpCodeRequest("123456"), req, res))
                .isInstanceOf(ChallengeInvalid.class);

        when(cookieSupport.readChallengeCookie(req)).thenReturn("   ");
        assertThatThrownBy(() -> controller.completeSignIn(new TotpCodeRequest("123456"), req, res))
                .isInstanceOf(ChallengeInvalid.class);

        when(cookieSupport.readChallengeCookie(req)).thenReturn("ch-1");
        when(authService.completeTotpSignIn("ch-1", "123456", "10.0.0.2", "UA")).thenThrow(new ChallengeInvalid());
        assertThatThrownBy(() -> controller.completeSignIn(new TotpCodeRequest("123456"), req, res))
                .isInstanceOf(ChallengeInvalid.class);
        verify(cookieSupport).clearChallengeCookie(req, res);

        AuthSession session = new AuthSession("acc-2", 900, "ref-2", NOW.plusSeconds(3600), true);
        when(authService.completeTotpSignIn("ch-1", "654321", "10.0.0.2", "UA")).thenReturn(session);
        ResponseEntity<TotpSignInResponse> ok = controller.completeSignIn(new TotpCodeRequest("654321"), req, res);
        assertThat(ok.getBody()).isEqualTo(new TotpSignInResponse("acc-2", 900, true));
        verify(cookieSupport).attachRefreshCookie(req, res, session);
    }
}
