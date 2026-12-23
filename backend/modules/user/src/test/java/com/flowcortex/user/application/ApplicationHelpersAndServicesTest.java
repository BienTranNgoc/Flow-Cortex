package com.flowcortex.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UnknownRoleException;
import com.flowcortex.user.api.UserQuery;
import com.flowcortex.user.api.UserView;
import com.flowcortex.user.audit.AuditReadRecorder;
import com.flowcortex.user.domain.AccountState;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import com.flowcortex.user.infrastructure.AppUserRepository;
import com.flowcortex.user.infrastructure.RefreshTokenRepository;
import com.flowcortex.user.infrastructure.RoleRepository;
import com.flowcortex.user.infrastructure.RoleRow;
import com.flowcortex.user.infrastructure.UserDirectoryRepository;
import com.flowcortex.user.infrastructure.UserEmail;
import com.flowcortex.user.infrastructure.UserName;
import com.flowcortex.user.passwordreset.PasswordResetProperties;
import com.flowcortex.user.pat.PersonalAccessTokenRepository;
import com.flowcortex.user.stepup.StepUpProofRepository;
import com.flowcortex.user.totp.LoginChallengeRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

class ApplicationHelpersAndServicesTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void userExportServiceCoversErrorsMaskedUnmaskedAndPagination() {
        AppUserRepository users = mock(AppUserRepository.class);
        UserDirectoryRepository directory = mock(UserDirectoryRepository.class);
        AdminPermissions perms = mock(AdminPermissions.class);
        AuditReadRecorder recorder = mock(AuditReadRecorder.class);
        UserExportService service = new UserExportService(users, directory, new UserExportProperties(1000),
                perms, recorder, JsonMapper.builder().build(), CLOCK);

        UUID callerId = UUID.randomUUID();
        when(users.findById(callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.export(callerId, UserQuery.all(), "1.1.1.1", "ua"))
                .isInstanceOf(NotFoundException.class);

        AppUser caller = new AppUser(callerId, callerId, "admin@e.com", "h", "Admin", Role.ADMIN, UserStatus.ACTIVE);
        when(users.findById(callerId)).thenReturn(Optional.of(caller));

        UserQuery unknownRoleQuery = new UserQuery("q", Optional.of("NOPE"), Optional.empty(), UserQuery.Sort.NEWEST);
        when(directory.roleExists("NOPE")).thenReturn(false);
        assertThatThrownBy(() -> service.export(callerId, unknownRoleQuery, "1.1.1.1", "ua"))
                .isInstanceOf(UnknownRoleException.class);

        UserQuery filtered = new UserQuery("alice", Optional.of("MEMBER"), Optional.of(AccountState.ACTIVE),
                UserQuery.Sort.EMAIL);
        when(directory.roleExists("MEMBER")).thenReturn(true);
        when(directory.count(callerId, filtered, NOW)).thenReturn(1001L);
        assertThatThrownBy(() -> service.export(callerId, filtered, "1.1.1.1", "ua"))
                .isInstanceOf(UnprocessableEntityException.class);

        UserView row = new UserView(UUID.randomUUID(), callerId, "alice@example.com", "Alice", "MEMBER", "Member",
                "ACTIVE", NOW, NOW, "alice", "ACTIVE", NOW, null, List.of("PASSWORD"), false, false, false);
        when(directory.count(callerId, filtered, NOW)).thenReturn(1L);
        when(directory.page(callerId, filtered, NOW, 0, UserExportService.BATCH_SIZE)).thenReturn(List.of(row));

        byte[] unmaskedCsv = service.export(callerId, filtered, "1.1.1.1", "ua");
        verify(recorder).recordOrRefuse(eq(callerId), eq(UserExportService.EXPORT_ACTION), eq("user"), eq(null),
                eq(null), any(), eq("1.1.1.1"), eq("ua"));
        assertThat(new String(unmaskedCsv, StandardCharsets.UTF_8)).contains("alice@example.com");

        doThrow(new AccessDeniedException("missing")).when(perms).require(callerId, Permission.USER_ACCOUNT_VIEW_PII);
        byte[] maskedCsv = service.export(callerId, UserQuery.all(), "1.1.1.1", "ua");
        assertThat(new String(maskedCsv, StandardCharsets.UTF_8)).doesNotContain("alice@example.com");
    }

    @Test
    void superAdminInvariantProtectsLastActiveSuperAdmin() {
        AppUserRepository users = mock(AppUserRepository.class);
        SuperAdminInvariant invariant = new SuperAdminInvariant(users);
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();

        AppUser member = new AppUser(id1, id1, "m@e.com", "h", "M", Role.MEMBER, UserStatus.ACTIVE);
        invariant.assertNotLastActive(member);

        AppUser suspendedAdmin = new AppUser(id1, id1, "a@e.com", "h", "A", Role.ADMIN, UserStatus.SUSPENDED);
        invariant.assertNotLastActive(suspendedAdmin);

        AppUser disabledAdmin = new AppUser(id1, id1, "d@e.com", "h", "D", Role.ADMIN, UserStatus.ACTIVE);
        disabledAdmin.deactivateAdmin(id2, NOW);
        invariant.assertNotLastActive(disabledAdmin);

        AppUser activeAdmin = new AppUser(id1, id1, "a@e.com", "h", "A", Role.ADMIN, UserStatus.ACTIVE);
        AppUser otherAdmin = new AppUser(id2, id2, "b@e.com", "h", "B", Role.ADMIN, UserStatus.ACTIVE);

        when(users.lockActiveSuperAdmins()).thenReturn(List.of(activeAdmin));
        assertThatThrownBy(() -> invariant.assertNotLastActive(activeAdmin)).isInstanceOf(ConflictException.class);

        when(users.lockActiveSuperAdmins()).thenReturn(List.of(activeAdmin, otherAdmin));
        invariant.assertNotLastActive(activeAdmin);
    }

    @Test
    void passwordResetRateLimitersAndException() {
        RateLimiters rateLimiters = mock(RateLimiters.class);
        RateLimiter ipLimiter = mock(RateLimiter.class);
        RateLimiter emailLimiter = mock(RateLimiter.class);
        RateLimiter submitLimiter = mock(RateLimiter.class);

        when(ipLimiter.definition()).thenReturn(new RateLimitDefinition("ip", 5, Duration.ofHours(1)));
        when(emailLimiter.definition()).thenReturn(new RateLimitDefinition("email", 3, Duration.ofHours(1)));
        when(submitLimiter.definition()).thenReturn(new RateLimitDefinition("sub", 5, Duration.ofHours(1)));
        when(rateLimiters.named(UserRateLimits.PASSWORD_RESET_IP)).thenReturn(ipLimiter);
        when(rateLimiters.named(UserRateLimits.PASSWORD_RESET_EMAIL)).thenReturn(emailLimiter);
        when(rateLimiters.named(UserRateLimits.PASSWORD_RESET_SUBMIT_IP)).thenReturn(submitLimiter);

        Bucket4jPasswordResetRateLimiter resetLimiter = new Bucket4jPasswordResetRateLimiter(rateLimiters);
        when(ipLimiter.tryAcquire("1.2.3.4")).thenReturn(Optional.empty());
        when(emailLimiter.tryAcquire("a@b.c")).thenReturn(Optional.empty());
        resetLimiter.acquire("1.2.3.4", "a@b.c");

        when(ipLimiter.tryAcquire("1.2.3.4")).thenReturn(Optional.of(Duration.ofMillis(1200)));
        assertThatThrownBy(() -> resetLimiter.acquire("1.2.3.4", "a@b.c"))
                .isInstanceOf(PasswordResetRateLimitedException.class)
                .satisfies(ex -> {
                    PasswordResetRateLimitedException limited = (PasswordResetRateLimitedException) ex;
                    assertThat(limited.getRetryAfterSeconds()).isEqualTo(2L);
                    assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2");
                });

        Bucket4jPasswordResetSubmitLimiter submit = new Bucket4jPasswordResetSubmitLimiter(rateLimiters);
        when(submitLimiter.tryAcquire("1.2.3.4")).thenReturn(Optional.empty(),
                Optional.of(Duration.ofSeconds(5)));
        submit.acquire("1.2.3.4");
        assertThatThrownBy(() -> submit.acquire("1.2.3.4")).isInstanceOf(PasswordResetRateLimitedException.class);
    }

    @Test
    void backgroundWorkGateDirectoryMapperRoleCatalogAndRetentionJob() {
        AppUserRepository users = mock(AppUserRepository.class);
        BackgroundWorkGateImpl gate = new BackgroundWorkGateImpl(users);
        assertThat(gate.allowed(List.of())).isEmpty();
        UUID id = UUID.randomUUID();
        when(users.findActiveWithoutDeletionRequest(List.of(id))).thenReturn(List.of(id));
        assertThat(gate.allowed(List.of(id))).containsExactly(id);

        UserDirectoryImpl directory = new UserDirectoryImpl(users, mock(MessageSource.class),
                mock(RequestLocale.class));
        AppUser user = new AppUser(id, id, "a@e.com", "h", "Alice", Role.MEMBER, UserStatus.ACTIVE);
        when(users.findById(id)).thenReturn(Optional.of(user));
        Optional<CurrentUser> current = directory.findById(id);
        assertThat(current).isPresent();
        assertThat(current.get().email()).isEqualTo("a@e.com");

        assertThat(directory.findEmailsByIds(List.of())).isEmpty();
        assertThat(directory.findNamesByIds(List.of())).isEmpty();
        when(users.findEmailsByIdIn(List.of(id))).thenReturn(List.of(new UserEmail(id, "a@e.com")));
        when(users.findNamesByIdIn(List.of(id))).thenReturn(List.of(new UserName(id, "Alice")));
        assertThat(directory.findEmailsByIds(List.of(id))).containsEntry(id, "a@e.com");
        assertThat(directory.findStoredNamesByIds(List.of(id))).containsEntry(id, "Alice");

        UserView view = AppUserMapper.toUserView(user, Map.of(), NOW, false, false);
        assertThat(view.roleName()).isEqualTo("MEMBER");
        assertThat(view.lockedUntil()).isNull();
        user.recordFailedLogin(1, Duration.ofMinutes(10), NOW);
        assertThat(AppUserMapper.toUserView(user, Map.of("MEMBER", "Member"), NOW, false, true).lockedUntil())
                .isAfter(NOW);
        assertThat(AppUserMapper.toUserView(user, Map.of(), NOW.plus(Duration.ofMinutes(11)), false, false)
                .lockedUntil()).isNull();

        RoleRepository roleRepo = mock(RoleRepository.class);
        RoleCatalog catalog = new RoleCatalog(roleRepo);
        assertThat(catalog.find(null)).isEmpty();
        RoleRow adminRole = new RoleRow("ADMIN", "Admin", true, true, true);
        RoleRow memberRole = new RoleRow("MEMBER", "Member", true, false, false);
        when(roleRepo.findByCode("ADMIN")).thenReturn(Optional.of(adminRole));
        when(roleRepo.findByCode("GHOST")).thenReturn(Optional.empty());
        when(roleRepo.findAll()).thenReturn(List.of(adminRole, memberRole));
        when(roleRepo.namesByCode()).thenReturn(Map.of("ADMIN", "Admin"));
        assertThat(catalog.require("ADMIN")).isEqualTo(adminRole);
        assertThatThrownBy(() -> catalog.require("GHOST")).isInstanceOf(LocalizedStatusException.class);
        assertThat(catalog.adminRoles()).containsExactly(adminRole);
        assertThat(catalog.names()).containsEntry("ADMIN", "Admin");

        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        AuthRetentionJob retentionJob = new AuthRetentionJob(jdbc, mock(RefreshTokenRepository.class),
                mock(StepUpProofRepository.class), mock(PersonalAccessTokenRepository.class),
                mock(LoginChallengeRepository.class), new AuthRetentionProperties(Duration.ofDays(30)), CLOCK);
        assertThat(retentionJob.name()).isEqualTo("user.auth-retention");
        assertThat(retentionJob.interval()).isEqualTo(Duration.ofHours(1));
        retentionJob.run();
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), any(SqlParameterSource.class));
    }

    @Test
    void rateLimitsPropertiesSafeReturnToAndOAuthCookies() {
        RateLimit rl = new RateLimit(5, Duration.ofHours(1));
        PasswordResetProperties prProps = new PasswordResetProperties(true, Duration.ofHours(1), rl, rl, rl);
        UserRateLimits limits = new UserRateLimits();
        assertThat(limits.passwordResetIp(prProps).name()).isEqualTo(UserRateLimits.PASSWORD_RESET_IP);
        assertThat(limits.passwordResetEmail(prProps).name()).isEqualTo(UserRateLimits.PASSWORD_RESET_EMAIL);
        assertThat(limits.passwordResetSubmitIp(prProps).name()).isEqualTo(UserRateLimits.PASSWORD_RESET_SUBMIT_IP);

        assertThat(new RefreshTokenProperties(null, null, 0).maxActivePerUser()).isEqualTo(10);
        assertThat(new AuthRetentionProperties(null).auditEvents()).isNull();
        assertThatThrownBy(() -> new AuthRetentionProperties(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AccessTokenProperties(null).accessTokenTtl()).isEqualTo(Duration.ofMinutes(15));
        assertThat(new UserExportProperties(100).maxRows()).isEqualTo(100);
        assertThatThrownBy(() -> new RateLimit(1, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThat(OpaqueTokens.generateRawToken()).isNotBlank();

        assertThat(SafeReturnTo.of("/home")).isEqualTo("/home");
        assertThat(SafeReturnTo.of("/bad\\path")).isEqualTo("/");
        assertThat(SafeReturnTo.of("/bad\u0001path")).isEqualTo("/");
        assertThat(SafeReturnTo.of("/bad uri")).isEqualTo("/");

        OAuthFlowState state = OAuthFlowState.begin("/app", true, Duration.ofMinutes(5), CLOCK);
        assertThat(state.codeChallenge()).isNotBlank();
        OAuthFlowCookieCodec codec = new OAuthFlowCookieCodec(new SecretKeySpec(new byte[32], "HmacSHA256"), CLOCK);
        String sealed = codec.seal(state);
        assertThat(codec.open(sealed)).contains(state);
        assertThat(codec.open("bad")).isEmpty();
    }
}
