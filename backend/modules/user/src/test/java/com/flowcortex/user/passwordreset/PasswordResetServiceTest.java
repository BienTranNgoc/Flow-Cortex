package com.flowcortex.user.passwordreset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocaleConfig;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.user.application.AccountCredentials;
import com.flowcortex.user.application.PasswordResetRateLimitedException;
import com.flowcortex.user.application.RateLimit;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import com.flowcortex.user.emailconfirm.EmailConfirmationService;
import com.flowcortex.user.infrastructure.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class PasswordResetServiceTest {

    private static final RateLimit HOURLY = new RateLimit(5, Duration.ofHours(1));

    private static PasswordResetService service(boolean enabled, String publicUrl, String mailHost) {
        return new PasswordResetService(mock(AppUserRepository.class), mock(EmailConfirmationService.class),
                mock(AccountCredentials.class), new PasswordResetProperties(enabled, Duration.ofHours(1), HOURLY,
                        HOURLY, HOURLY), Clock.systemUTC(), publicUrl, mailHost);
    }

    @Test
    void resetOnWithoutAPublicUrlOrAMailHostRefusesToStartNamingWhatIsMissing() {
        for (String blank : new String[] {"", "  ", null}) {
            assertThatThrownBy(() -> service(true, blank, "mailpit"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("FLOWCORTEX_APP_PUBLIC_URL");
            assertThatThrownBy(() -> service(true, "https://app.example.com", blank))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("SPRING_MAIL_HOST");
        }
    }

    @Test
    void completingAResetRevokesEveryCredentialOfTheAccount() {
        AppUser account = new AppUser(UUID.randomUUID(), UUID.randomUUID(), "admin@example.com", "old", "Admin",
                Role.ADMIN, UserStatus.ACTIVE);
        EmailConfirmationService links = mock(EmailConfirmationService.class);
        when(links.spendPasswordReset("raw")).thenReturn(Optional.of(account));
        AccountCredentials credentials = mock(AccountCredentials.class);
        PasswordResetService resets = new PasswordResetService(mock(AppUserRepository.class), links, credentials,
                new PasswordResetProperties(false, Duration.ofHours(1), HOURLY, HOURLY, HOURLY), Clock.systemUTC(),
                "", "");

        resets.reset("raw", "new-hash");

        verify(credentials).revokeAllFor(account.getId());
    }

    @Test
    void resetOffStartsWithoutEither() {
        assertThat(service(false, "", "")).isNotNull();
    }

    @Test
    void theRefusedLinkProblemReadsInTheRequestsLanguage() {
        try (AnnotationConfigApplicationContext messages = new AnnotationConfigApplicationContext(LocaleConfig.class)) {
            var detail = PasswordResetService.linkInvalid().getDetail();

            assertThat(messages.getMessage(detail, Locale.ENGLISH)).isEqualTo("This reset link is no longer valid");
            assertThat(messages.getMessage(detail, Locale.forLanguageTag("vi")))
                    .isEqualTo("Liên kết đặt lại mật khẩu này không còn hiệu lực. Hãy yêu cầu gửi liên kết mới.");
            PasswordResetRateLimitedException limited = new PasswordResetRateLimitedException(Duration.ofSeconds(5));
            assertThat(messages.getMessage(new LocalizedMessage(limited.getDetailMessageCode()), Locale.ENGLISH))
                    .isEqualTo("Too many reset requests. Try again later.");
            assertThat(messages.getMessage(new LocalizedMessage(limited.getDetailMessageCode()),
                    Locale.forLanguageTag("vi"))).startsWith("Bạn đã yêu cầu đặt lại mật khẩu quá nhiều lần");
        }
    }

    @Test
    void aValidityThatIsNotPositiveIsRefusedNamingTheProperty() {
        assertThatThrownBy(() -> new PasswordResetProperties(true, Duration.ZERO, HOURLY, HOURLY, HOURLY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("flowcortex.auth.password-reset.validity");
        assertThatThrownBy(() -> new PasswordResetProperties(true, Duration.ofSeconds(-1), HOURLY, HOURLY, HOURLY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PasswordResetProperties(true, null, HOURLY, HOURLY, HOURLY).validity()).isNull();
        assertThat(service(true, "https://app.example.com", "mailpit")).isNotNull();
    }

    @Test
    void requestCoversAllResetRequestOutcomes() {
        AppUserRepository users = mock(AppUserRepository.class);
        EmailConfirmationService links = mock(EmailConfirmationService.class);
        PasswordResetService resets = new PasswordResetService(users, links, mock(AccountCredentials.class),
                new PasswordResetProperties(false, Duration.ofHours(1), HOURLY, HOURLY, HOURLY), Clock.systemUTC(),
                "", "");

        when(users.findIdByEmail("missing@example.com")).thenReturn(Optional.empty());
        assertThat(resets.request("missing@example.com")).isInstanceOf(ResetRequestPolicy.Skip.class);

        UUID id1 = UUID.randomUUID();
        AppUser active = new AppUser(id1, id1, "active@example.com", "hash", "A", Role.MEMBER, UserStatus.ACTIVE);
        when(users.findIdByEmail("active@example.com")).thenReturn(Optional.of(id1));
        when(users.findByIdForUpdate(id1)).thenReturn(Optional.of(active));
        assertThat(resets.request("active@example.com")).isInstanceOf(ResetRequestPolicy.ResetLink.class);
        verify(links).mailPasswordReset(active, Duration.ofHours(1));

        UUID id2 = UUID.randomUUID();
        AppUser googleOnly = AppUser.googleSignedUp(id2, id2, "g@example.com", "sub", "G");
        when(users.findIdByEmail("g@example.com")).thenReturn(Optional.of(id2));
        when(users.findByIdForUpdate(id2)).thenReturn(Optional.of(googleOnly));
        assertThat(resets.request("g@example.com")).isInstanceOf(ResetRequestPolicy.GoogleNotice.class);
        verify(links).mailGoogleSignInNotice(googleOnly);

        UUID id3 = UUID.randomUUID();
        AppUser suspended = new AppUser(id3, id3, "s@example.com", "hash", "S", Role.MEMBER, UserStatus.SUSPENDED);
        when(users.findIdByEmail("s@example.com")).thenReturn(Optional.of(id3));
        when(users.findByIdForUpdate(id3)).thenReturn(Optional.of(suspended));
        assertThat(resets.request("s@example.com")).isInstanceOf(ResetRequestPolicy.Skip.class);

        UUID id4 = UUID.randomUUID();
        AppUser unconfirmed = AppUser.selfRegistered(id4, id4, "u@example.com", "hash", "U", "L", null, null);
        when(users.findIdByEmail("u@example.com")).thenReturn(Optional.of(id4));
        when(users.findByIdForUpdate(id4)).thenReturn(Optional.of(unconfirmed));
        assertThat(resets.request("u@example.com")).isInstanceOf(ResetRequestPolicy.ExistingLink.class);
        verify(links).reissueLinkFor(unconfirmed, EmailConfirmationService.LinkRequest.PASSWORD_RESET);
    }

    @Test
    void isOpenResetLinkAndInvalidOrInactiveReset() {
        EmailConfirmationService links = mock(EmailConfirmationService.class);
        PasswordResetService resets = new PasswordResetService(mock(AppUserRepository.class), links,
                mock(AccountCredentials.class),
                new PasswordResetProperties(false, Duration.ofHours(1), HOURLY, HOURLY, HOURLY), Clock.systemUTC(),
                "", "");

        when(links.isOpenPasswordReset("ok")).thenReturn(true);
        when(links.isOpenPasswordReset("bad")).thenReturn(false);
        assertThat(resets.isOpenResetLink("ok")).isTrue();
        assertThat(resets.isOpenResetLink("bad")).isFalse();

        when(links.spendPasswordReset("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resets.reset("missing", "hash"))
                .isInstanceOf(com.flowcortex.shared.web.UnprocessableEntityException.class);

        AppUser suspended = new AppUser(UUID.randomUUID(), UUID.randomUUID(), "s@example.com", "old", "S",
                Role.MEMBER, UserStatus.SUSPENDED);
        when(links.spendPasswordReset("susp")).thenReturn(Optional.of(suspended));
        assertThatThrownBy(() -> resets.reset("susp", "hash"))
                .isInstanceOf(com.flowcortex.shared.web.UnprocessableEntityException.class);
    }
}
