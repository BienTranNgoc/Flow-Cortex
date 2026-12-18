package com.flowcortex.user.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.api.AccountPreferences;
import com.flowcortex.user.api.AuthService;
import com.flowcortex.user.api.AuthSession;
import com.flowcortex.user.api.OwnProfile;
import com.flowcortex.user.api.OwnProfiles;
import com.flowcortex.user.api.PasswordSetup;
import com.flowcortex.user.api.PreferencesView;
import com.flowcortex.user.api.UnknownRoleException;
import com.flowcortex.user.api.UserQuery;
import com.flowcortex.user.api.UserQuery.Sort;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserView;
import com.flowcortex.user.application.JwtClaims;
import com.flowcortex.user.application.UserExportService;
import com.flowcortex.user.audit.AuditReadRecorder;
import com.flowcortex.user.domain.AccountState;
import com.flowcortex.user.preferences.PrivacySettings;
import com.flowcortex.user.preferences.SidebarMode;
import com.flowcortex.user.preferences.StatsVisibility;
import com.flowcortex.user.preferences.Theme;
import com.flowcortex.user.preferences.UiPreferences;
import com.flowcortex.user.preferences.Visibility;
import com.flowcortex.user.profile.UsernameChangeTooSoonException;
import com.flowcortex.user.web.AccountPreferencesController.LocaleRequest;
import com.flowcortex.user.web.AccountPreferencesController.LocaleResponse;
import com.flowcortex.user.web.OwnProfileController.OwnProfileResponse;
import com.flowcortex.user.web.OwnProfileController.UsernameRequest;
import com.flowcortex.user.web.PasswordController.SetPasswordRequest;
import com.flowcortex.user.web.UserIdentityController.IdentityResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.ObjectMapper;

class WebSupportControllersTest {

    private static final Instant NOW = Instant.parse("2026-10-14T12:00:00Z");

    private static Jwt jwt(UUID id, boolean mfa) {
        Jwt.Builder b = Jwt.withTokenValue("t").header("alg", "none").subject(id.toString());
        if (mfa) {
            b.claim(JwtClaims.MFA, true);
        }
        return b.build();
    }

    @Test
    void accountPreferencesControllerGetSetLocaleAndPatches() throws Exception {
        AccountPreferences prefs = mock(AccountPreferences.class);
        AccountPreferencesController controller = new AccountPreferencesController(prefs);
        UUID id = UUID.randomUUID();
        Jwt jwt = jwt(id, false);
        ObjectMapper mapper = new ObjectMapper();

        PreferencesView view = new PreferencesView("vi", new UiPreferences(Theme.DARK, SidebarMode.RAIL),
                new PrivacySettings(Visibility.EVERYONE, Visibility.EVERYONE, Visibility.FOLLOWERS,
                        StatsVisibility.SHOW));
        when(prefs.get(id)).thenReturn(view);
        assertThat(controller.get(jwt)).isEqualTo(view);

        assertThat(controller.setLocale(jwt, new LocaleRequest("vi"))).isEqualTo(new LocaleResponse("vi"));
        verify(prefs).setLocale(id, "vi");

        UiPreferences ui = new UiPreferences(Theme.DARK, null);
        when(prefs.mergeUi(id, ui)).thenReturn(ui);
        assertThat(controller.patchUi(jwt, mapper.readTree("{\"theme\":\"dark\"}"))).isEqualTo(ui);

        assertThatThrownBy(() -> controller.patchUi(jwt, mapper.readTree("{\"theme\":\"neon\"}")))
                .isInstanceOf(LocalizedStatusException.class);

        PrivacySettings privacy = new PrivacySettings(Visibility.ONLY_ME, null, null, null);
        when(prefs.mergePrivacy(id, privacy)).thenReturn(privacy);
        assertThat(controller.patchPrivacy(jwt, mapper.readTree("{\"profile\":\"only_me\"}"))).isEqualTo(privacy);

        assertThatThrownBy(() -> controller.patchPrivacy(jwt, mapper.readTree("{\"profile\":\"invalid\"}")))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void ownProfileControllerGetAndChangeUsername() {
        OwnProfiles profiles = mock(OwnProfiles.class);
        OwnProfileController controller = new OwnProfileController(profiles);
        UUID id = UUID.randomUUID();
        Jwt jwt = jwt(id, false);
        OwnProfile profile = new OwnProfile("Alice", "Alice", "Smith", "alice_1", NOW);

        when(profiles.get(id)).thenReturn(profile);
        OwnProfileResponse got = controller.get(jwt);
        assertThat(got.username()).isEqualTo("alice_1");

        when(profiles.changeUsername(id, "alice_2")).thenReturn(new OwnProfile("Alice", "Alice", "Smith", "alice_2", NOW));
        assertThat(controller.changeUsername(jwt, new UsernameRequest("alice_2")).username()).isEqualTo("alice_2");
    }

    @Test
    void passwordControllerSetPasswordAttachesRefreshCookie() {
        AuthService authService = mock(AuthService.class);
        RefreshCookieSupport cookieSupport = mock(RefreshCookieSupport.class);
        PasswordController controller = new PasswordController(authService, cookieSupport);
        UUID id = UUID.randomUUID();
        Jwt jwt = jwt(id, true);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "JUnit");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AuthSession session = new AuthSession("acc-1", 600, "ref-1", NOW.plusSeconds(3600), false);
        when(authService.setPassword(eq(id), any(PasswordSetup.class), eq(true), eq("10.0.0.1"), eq("JUnit")))
                .thenReturn(session);

        var response = controller.setPassword(jwt,
                new SetPasswordRequest("setup-tok", "Pass1234!", "Alice", "Smith", "alice"), req, res);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().accessToken()).isEqualTo("acc-1");
        verify(cookieSupport).attachRefreshCookie(req, res, session);
    }

    @Test
    void userExportControllerExportsCsvWithAttachmentHeader() {
        UserExportService exportService = mock(UserExportService.class);
        UserExportController controller = new UserExportController(exportService,
                Clock.fixed(NOW, ZoneOffset.UTC));
        UUID id = UUID.randomUUID();
        Jwt jwt = jwt(id, false);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "Browser");

        byte[] csv = "id,email\n".getBytes(StandardCharsets.UTF_8);
        UserQuery expectedQuery = new UserQuery("ali", Optional.of("MEMBER"), Optional.of(AccountState.ACTIVE),
                Sort.EMAIL);
        when(exportService.export(id, expectedQuery, "127.0.0.1", "Browser")).thenReturn(csv);

        ResponseEntity<byte[]> response = controller.export(jwt, "ali", "MEMBER", "active", "email", req);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(csv);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment;");
    }

    @Test
    void userIdentityControllerRecordsAuditAndReturnsNoStore() {
        UserService userService = mock(UserService.class);
        AuditReadRecorder recorder = mock(AuditReadRecorder.class);
        UserIdentityController controller = new UserIdentityController(userService, recorder);

        UUID callerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        Jwt jwt = jwt(callerId, false);
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.2");
        req.addHeader(HttpHeaders.USER_AGENT, "Agent");

        UserView view = new UserView(targetId, callerId, "alice@example.com", "Alice Smith", "MEMBER", "Member",
                "ACTIVE", NOW, NOW, "alice", "active", NOW, null, List.of("password"), false, false, false);
        when(userService.getUser(callerId, targetId)).thenReturn(view);

        ResponseEntity<IdentityResponse> response = controller.reveal(jwt, targetId, req);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo(CacheControl.noStore().getHeaderValue());
        assertThat(response.getBody()).isEqualTo(new IdentityResponse(targetId, "alice@example.com", "Alice Smith"));
        verify(recorder).recordOrRefuse(eq(callerId), eq(UserIdentityController.REVEAL_ACTION), eq("user"),
                eq(targetId.toString()), any(), eq(null), eq("127.0.0.2"), eq("Agent"));
    }

    @Test
    void problemHandlersBuildLocalizedProblemDetails() {
        MessageSource messages = mock(MessageSource.class);
        LocaleResolver localeResolver = mock(LocaleResolver.class);
        MockHttpServletRequest req = new MockHttpServletRequest();
        when(localeResolver.resolveLocale(req)).thenReturn(Locale.ENGLISH);

        UsernameProblemHandler usernameHandler = new UsernameProblemHandler(messages, localeResolver);
        UsernameChangeTooSoonException tooSoon = new UsernameChangeTooSoonException(NOW);
        when(messages.getMessage(eq(UsernameChangeTooSoonException.MESSAGE_KEY), any(Object[].class),
                eq(Locale.ENGLISH))).thenReturn("Wait until Oct 14, 2026");

        ProblemDetail tooSoonDetail = usernameHandler.handleTooSoon(tooSoon, req);
        assertThat(tooSoonDetail.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(tooSoonDetail.getProperties()).containsEntry("code", UsernameChangeTooSoonException.CODE)
                .containsEntry("nextChangeAt", NOW.toString())
                .containsEntry("errors", Map.of("username", "Wait until Oct 14, 2026"));

        UsersProblemHandler usersHandler = new UsersProblemHandler(messages, localeResolver);
        UnknownRoleException unknownRole = new UnknownRoleException("NOPE");
        when(messages.getMessage(unknownRole.getDetail(), Locale.ENGLISH)).thenReturn("Unknown role NOPE");

        ProblemDetail roleDetail = usersHandler.handleUnknownRole(unknownRole, req);
        assertThat(roleDetail.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());
        assertThat(roleDetail.getProperties()).containsEntry("code", UnknownRoleException.CODE)
                .containsEntry("errors", Map.of("role", "Unknown role NOPE"));
    }
}
