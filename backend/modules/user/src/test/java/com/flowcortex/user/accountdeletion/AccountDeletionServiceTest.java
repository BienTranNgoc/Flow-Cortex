package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.accountdeletion.AccountDeletionRequest.State;
import com.flowcortex.user.accountdeletion.AccountDeletionRequestRepository.Projection;
import com.flowcortex.user.accountdeletion.AccountDeletionService.Accepted;
import com.flowcortex.user.accountdeletion.AccountDeletionService.Status;
import com.flowcortex.user.accountdeletion.DeletionEligibility.Eligibility;
import com.flowcortex.user.accountdeletion.DeletionEligibility.Reason;
import com.flowcortex.user.api.StepUpProofs;
import com.flowcortex.user.api.StepUpPurpose;
import com.flowcortex.user.api.StepUpRequiredException;
import com.flowcortex.user.application.AccountCredentials;
import com.flowcortex.user.application.AuditEventWriter;
import com.flowcortex.user.application.AuthEventType;
import com.flowcortex.user.application.RoleCatalog;
import com.flowcortex.user.infrastructure.AppUserRepository;
import com.flowcortex.user.infrastructure.RoleRow;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AccountDeletionServiceTest {

    private final Settings settings = mock(Settings.class);
    private final Instant now = Instant.parse("2026-03-01T10:00:00.123456Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final StepUpProofs stepUpProofs = mock(StepUpProofs.class);
    private final DeletionEligibility eligibility = mock(DeletionEligibility.class);
    private final AccountDeletionRequestRepository requests = mock(AccountDeletionRequestRepository.class);
    private final AccountCredentials credentials = mock(AccountCredentials.class);
    private final AuditEventWriter audit = mock(AuditEventWriter.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final RoleCatalog roles = mock(RoleCatalog.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final AccountDeletionService service = new AccountDeletionService(
            settings, clock, stepUpProofs, eligibility, requests, credentials, audit, users, roles, txManager);
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(settings.get(AccountDeletionSettingKeys.ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.DEFAULT));
        when(settings.get(AccountDeletionSettingKeys.GRACE_PERIOD_DAYS))
                .thenReturn(new SettingRead<>(30, 30, SettingSource.DEFAULT));
    }

    private void stubEndUser() {
        when(users.findRoleCodeById(userId)).thenReturn(Optional.of("MEMBER"));
        when(roles.find("MEMBER")).thenReturn(Optional.of(new RoleRow("MEMBER", "Member", true, false, false)));
    }

    @Test
    void statusReturnsNoneAndPendingStates() {
        when(requests.projection(userId)).thenReturn(Optional.empty());
        Status none = service.status(userId);
        assertThat(none.enabled()).isTrue();
        assertThat(none.gracePeriodDays()).isEqualTo(30);
        assertThat(none.state()).isEqualTo(AccountDeletionState.NONE);
        assertThat(none.requestedAt()).isNull();

        Instant req = now.minusSeconds(60);
        Instant sched = now.plusSeconds(600);
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(req, sched)));
        Status pending = service.status(userId);
        assertThat(pending.state()).isEqualTo(AccountDeletionState.PENDING);
        assertThat(pending.requestedAt()).isEqualTo(req);
        assertThat(pending.scheduledAt()).isEqualTo(sched);
    }

    @Test
    void eligibilityWrapsUnavailableIn503() {
        when(eligibility.evaluate(userId)).thenThrow(new EligibilityUnavailableException("cond", new RuntimeException()));

        assertThatThrownBy(() -> service.eligibility(userId))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void requestRefusesWhenTurnedOffOrStaffOrMissingUser() {
        when(settings.get(AccountDeletionSettingKeys.ENABLED))
                .thenReturn(new SettingRead<>(false, false, SettingSource.STORED));
        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        when(settings.get(AccountDeletionSettingKeys.ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.DEFAULT));
        when(users.findRoleCodeById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(NotFoundException.class);

        when(users.findRoleCodeById(userId)).thenReturn(Optional.of("ADMIN"));
        when(roles.find("ADMIN")).thenReturn(Optional.of(new RoleRow("ADMIN", "Admin", true, true, true)));
        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void requestReturnsExistingOnRepeatOrStepUpTwinRace() {
        stubEndUser();
        Instant reqAt = now.minusSeconds(100);
        Instant schedAt = now.plusSeconds(1000);
        UUID existingId = UUID.randomUUID();

        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(reqAt, schedAt)));
        when(requests.findPending(userId)).thenReturn(Optional.of(
                new AccountDeletionRequest(existingId, userId, State.PENDING, reqAt, schedAt, null)));

        Accepted repeat = service.request(userId, "p", "1.1.1.1", "ua");
        assertThat(repeat.requestId()).isEqualTo(existingId);
        assertThat(repeat.state()).isEqualTo(AccountDeletionState.PENDING);

        when(requests.projection(userId))
                .thenReturn(Optional.of(new Projection(null, null)))
                .thenReturn(Optional.of(new Projection(reqAt, schedAt)));
        doThrow(new StepUpRequiredException())
                .when(stepUpProofs).consume(userId, StepUpPurpose.ACCOUNT_DELETION, "p");

        Accepted twin = service.request(userId, "p", "1.1.1.1", "ua");
        assertThat(twin.requestId()).isEqualTo(existingId);
    }

    @Test
    void requestRethrowsStepUpRequiredWhenNoTwinCreated() {
        stubEndUser();
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(null, null)));
        doThrow(new StepUpRequiredException())
                .when(stepUpProofs).consume(userId, StepUpPurpose.ACCOUNT_DELETION, "p");

        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(StepUpRequiredException.class);
    }

    @Test
    void requestRejectsWhenBlocked() {
        stubEndUser();
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(null, null)));
        when(eligibility.evaluate(userId))
                .thenReturn(new Eligibility(false, List.of(new Reason("open_order", "Open order"))));

        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void requestCreatesRequestRevokesCredentialsAndWritesAudit() {
        stubEndUser();
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(null, null)));
        when(eligibility.evaluate(userId)).thenReturn(new Eligibility(true, List.of()));
        when(requests.setProjection(eq(userId), eq(now), any())).thenReturn(1);

        Accepted accepted = service.request(userId, "p", "1.1.1.1", "ua");

        assertThat(accepted.state()).isEqualTo(AccountDeletionState.PENDING);
        assertThat(accepted.requestedAt()).isEqualTo(now);
        verify(requests).insertPending(eq(accepted.requestId()), eq(userId), eq(now), eq(accepted.scheduledAt()));
        verify(credentials).revokeAllFor(userId);
        verify(audit).write(eq(AuthEventType.ACCOUNT_DELETION_REQUESTED), eq(userId), eq("1.1.1.1"), eq("ua"), any());
    }

    @Test
    void requestHandlesConcurrentProjectionLossAndDuplicateKey() {
        stubEndUser();
        Instant reqAt = now.minusSeconds(10);
        Instant schedAt = now.plusSeconds(100);
        UUID existingId = UUID.randomUUID();
        when(requests.projection(userId)).thenReturn(Optional.of(new Projection(null, null)));
        when(eligibility.evaluate(userId)).thenReturn(new Eligibility(true, List.of()));
        when(requests.findPending(userId)).thenReturn(Optional.of(
                new AccountDeletionRequest(existingId, userId, State.PENDING, reqAt, schedAt, null)));

        when(requests.setProjection(eq(userId), eq(now), any())).thenReturn(0);
        assertThat(service.request(userId, "p", "1.1.1.1", "ua").requestId()).isEqualTo(existingId);

        when(requests.setProjection(eq(userId), eq(now), any())).thenReturn(1);
        doThrow(new DuplicateKeyException("dup")).when(requests).insertPending(any(), eq(userId), eq(now), any());
        assertThat(service.request(userId, "p", "1.1.1.1", "ua").requestId()).isEqualTo(existingId);

        when(requests.findPending(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.request(userId, "p", "1.1.1.1", "ua"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cancelSucceedsOrThrows422Or409() {
        when(requests.cancelPending(userId, now)).thenReturn(1);
        assertThat(service.cancel(userId, "1.1.1.1", "ua")).isEqualTo(now);
        verify(requests).clearProjection(userId);
        verify(audit).write(eq(AuthEventType.ACCOUNT_DELETION_CANCELLED), eq(userId), eq("1.1.1.1"), eq("ua"), any());

        when(requests.cancelPending(userId, now)).thenReturn(0);
        when(requests.projection(userId)).thenReturn(Optional.of(
                new Projection(now.minusSeconds(100), now.minusSeconds(1))));
        assertThatThrownBy(() -> service.cancel(userId, "1.1.1.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        when(requests.projection(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.cancel(userId, "1.1.1.1", "ua"))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }
}
