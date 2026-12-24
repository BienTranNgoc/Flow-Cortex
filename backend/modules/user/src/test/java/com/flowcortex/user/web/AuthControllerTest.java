package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.accountdeletion.AccountDeletionGate;
import com.flowcortex.user.api.AccessTokenResponse;
import com.flowcortex.user.api.AuthService;
import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.api.ConfirmedEmailSession;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.OwnProfiles;
import com.flowcortex.user.api.SessionOutcome;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.application.JwtClaims;
import com.flowcortex.user.application.RoleCatalog;
import com.flowcortex.user.authz.CallerFacts;
import com.flowcortex.user.authz.CallerFactsLoader;
import com.flowcortex.user.phone.PhoneGate;
import com.flowcortex.user.totp.TotpService;
import com.flowcortex.user.web.AuthController.ConfirmEmailRequest;
import com.flowcortex.user.web.AuthController.ConfirmEmailResponse;
import com.flowcortex.user.web.AuthController.ConfirmationSentResponse;
import com.flowcortex.user.web.AuthController.ForgotPasswordRequest;
import com.flowcortex.user.web.AuthController.LoginRequest;
import com.flowcortex.user.web.AuthController.MeResponse;
import com.flowcortex.user.web.AuthController.PasswordResetResponse;
import com.flowcortex.user.web.AuthController.ProfileUpdateRequest;
import com.flowcortex.user.web.AuthController.RegisterRequest;
import com.flowcortex.user.web.AuthController.ResendConfirmationRequest;
import com.flowcortex.user.web.AuthController.ResetPasswordRequest;
import com.flowcortex.user.web.AuthController.ResetRequestedResponse;
import com.flowcortex.user.web.AuthController.TotpChallengeResponse;
import com.flowcortex.user.web.AuthController.TotpLinkChallengeResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

class AuthControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    private AuthService authService;
    private UserDirectory userDirectory;
    private OwnProfiles ownProfiles;
    private RefreshCookieSupport cookieSupport;
    private CallerFactsLoader callerFacts;
    private PhoneGate phoneGate;
    private AccountDeletionGate accountDeletionGate;
    private RoleCatalog roleCatalog;
    private TotpService totp;
    private AuthController controller;
    private MockHttpServletRequest req;
    private MockHttpServletResponse res;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        userDirectory = mock(UserDirectory.class);
        ownProfiles = mock(OwnProfiles.class);
        cookieSupport = mock(RefreshCookieSupport.class);
        callerFacts = mock(CallerFactsLoader.class);
        phoneGate = mock(PhoneGate.class);
        accountDeletionGate = mock(AccountDeletionGate.class);
        roleCatalog = mock(RoleCatalog.class);
        totp = mock(TotpService.class);
        controller = new AuthController(authService, userDirectory, ownProfiles, cookieSupport, callerFacts, phoneGate,
                accountDeletionGate, roleCatalog, totp);
        req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "UA");
        res = new MockHttpServletResponse();
    }

    @Test
    void loginHandlesChallengedAndOpened() {
        SessionOutcome.Challenged challenged = new SessionOutcome.Challenged("ch", Duration.ofMinutes(5));
        when(authService.login("a@b.com", "pw", true, "10.0.0.1", "UA")).thenReturn(challenged);
        ResponseEntity<?> r1 = controller.login(new LoginRequest("a@b.com", "pw", true), req, res);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(r1.getBody()).isInstanceOf(TotpChallengeResponse.class);
        verify(cookieSupport).attachChallengeCookie(req, res, challenged);

        AuthSession session = new AuthSession("acc", 600, "ref", NOW.plusSeconds(3600), false);
        when(authService.login("a@b.com", "pw", false, "10.0.0.1", "UA"))
                .thenReturn(new SessionOutcome.Opened(session));
        ResponseEntity<?> r2 = controller.login(new LoginRequest("a@b.com", "pw", null), req, res);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(cookieSupport).attachRefreshCookie(req, res, session);
    }

    @Test
    void registerHandlesConfirmationRequiredAndImmediateSession() {
        when(authService.register("a@b.com", "Pass1234!", "A", "B", "ab_1", false, "10.0.0.1", "UA"))
                .thenReturn(Optional.empty());
        ResponseEntity<?> r1 = controller.register(
                new RegisterRequest("A", "B", "ab_1", "a@b.com", "Pass1234!", null), req, res);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(r1.getBody()).isEqualTo(ConfirmationSentResponse.SENT);

        AuthSession session = new AuthSession("acc", 600, "ref", NOW.plusSeconds(3600), true);
        when(authService.register("a@b.com", "Pass1234!", "A", "B", "ab_1", true, "10.0.0.1", "UA"))
                .thenReturn(Optional.of(session));
        ResponseEntity<?> r2 = controller.register(
                new RegisterRequest("A", "B", "ab_1", "a@b.com", "Pass1234!", true), req, res);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        verify(cookieSupport).attachRefreshCookie(req, res, session);
    }

    @Test
    void confirmEmailAndPasswordLinkHandleChallengedAndOpened() {
        SessionOutcome.Challenged challenged = new SessionOutcome.Challenged("ch", Duration.ofMinutes(5));
        ConfirmedEmailSession chSession = new ConfirmedEmailSession(challenged, true, "setup-1");
        when(authService.confirmEmail("tok-1", "10.0.0.1", "UA")).thenReturn(chSession);
        ResponseEntity<?> r1 = controller.confirmEmail(new ConfirmEmailRequest("tok-1"), req, res);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(r1.getBody()).isInstanceOf(TotpLinkChallengeResponse.class);

        AuthSession session = new AuthSession("acc", 600, "ref", NOW.plusSeconds(3600), false);
        ConfirmedEmailSession openSession = new ConfirmedEmailSession(new SessionOutcome.Opened(session), false, null);
        when(authService.openPasswordLink("tok-2", "10.0.0.1", "UA")).thenReturn(openSession);
        ResponseEntity<?> r2 = controller.openPasswordLink(new ConfirmEmailRequest("tok-2"), req, res);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r2.getBody()).isEqualTo(new ConfirmEmailResponse("acc", 600, false, null));
    }

    @Test
    void resendForgotResetRefreshAndLogout() {
        assertThat(controller.resendConfirmation(new ResendConfirmationRequest("a@b.com"), req).getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED);
        verify(authService).resendConfirmation("a@b.com", "10.0.0.1", "UA");

        ForgotPasswordRequest stripped = new ForgotPasswordRequest("  a@b.com  ");
        assertThat(stripped.email()).isEqualTo("a@b.com");
        assertThat(new ForgotPasswordRequest(null).email()).isNull();
        assertThat(controller.forgotPassword(stripped, req).getBody()).isEqualTo(ResetRequestedResponse.REQUESTED);

        when(authService.resetPassword("tok", "Pass1234!", "10.0.0.1", "UA")).thenReturn("a@b.com");
        ResponseEntity<PasswordResetResponse> reset = controller.resetPassword(
                new ResetPasswordRequest("tok", "Pass1234!"), req);
        assertThat(reset.getBody()).isEqualTo(new PasswordResetResponse(PasswordResetResponse.RESET, "a@b.com"));

        when(cookieSupport.readRefreshCookie(req)).thenReturn(null);
        assertThatThrownBy(() -> controller.refresh(req, res)).isInstanceOf(BadCredentialsException.class);
        verify(cookieSupport).clearRefreshCookie(req, res);

        when(cookieSupport.readRefreshCookie(req)).thenReturn("bad-ref");
        when(authService.refresh("bad-ref", "10.0.0.1", "UA")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.refresh(req, res)).isInstanceOf(BadCredentialsException.class);

        AuthSession session = new AuthSession("acc2", 600, "ref2", NOW.plusSeconds(3600), true);
        when(cookieSupport.readRefreshCookie(req)).thenReturn("good-ref");
        when(authService.refresh("good-ref", "10.0.0.1", "UA")).thenReturn(Optional.of(session));
        ResponseEntity<AccessTokenResponse> refreshed = controller.refresh(req, res);
        assertThat(refreshed.getBody().accessToken()).isEqualTo("acc2");
        verify(cookieSupport).attachRefreshCookie(req, res, session);

        assertThat(controller.logout(req, res).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(authService).logout(Optional.of("good-ref"), "10.0.0.1", "UA");
    }

    @Test
    void meAndUpdateProfileReturnMeResponseOrThrowNotFound() {
        UUID id = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(id.toString()).claim(JwtClaims.MFA, true)
                .build();

        when(userDirectory.findById(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.me(jwt)).isInstanceOf(NotFoundException.class);

        CurrentUser current = new CurrentUser(id, id, "a@b.com", "Alice", "SUPPORT", "ACTIVE", true, false);
        when(userDirectory.findById(id)).thenReturn(Optional.of(current));
        when(roleCatalog.names()).thenReturn(Map.of("SUPPORT", "Support"));
        when(totp.isEnabled(id)).thenReturn(true);
        when(totp.isRequired("SUPPORT")).thenReturn(true);
        when(callerFacts.load(id, true))
                .thenReturn(new CallerFacts(false, false, true, true, Set.of(Permission.USER_ACCOUNT_VIEW)));
        when(phoneGate.holds(id)).thenReturn(false);
        when(accountDeletionGate.view(id)).thenReturn(Optional.empty());

        ResponseEntity<MeResponse> me = controller.me(jwt);
        assertThat(me.getBody().roleName()).isEqualTo("Support");
        assertThat(me.getBody().permissions()).containsExactly(Permission.USER_ACCOUNT_VIEW);

        ResponseEntity<MeResponse> updated = controller.updateProfile(jwt,
                new ProfileUpdateRequest("Alice S", "Alice", "S"));
        verify(ownProfiles).updateNames(id, "Alice S", "Alice", "S");
        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
