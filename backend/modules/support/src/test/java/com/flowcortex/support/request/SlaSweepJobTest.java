package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.support.config.SupportSlaProperties;
import com.flowcortex.support.config.SupportSlaSettings;
import com.flowcortex.support.request.SlaAlertRepository.SlaRow;
import com.flowcortex.user.api.AdminAssignee;
import com.flowcortex.user.api.AdminPermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class SlaSweepJobTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final SlaAlertRepository alerts = mock(SlaAlertRepository.class);
    private final Settings settings = mock(Settings.class);
    private final AdminPermissions permissions = mock(AdminPermissions.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final SupportSlaProperties properties = new SupportSlaProperties(true, 24, 18, 5, 3,
            Duration.ofMinutes(10));
    private final SlaSweepJob job = new SlaSweepJob(alerts, settings, permissions, events, txManager,
            Clock.fixed(NOW, ZoneOffset.UTC), properties);

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        when(settings.get(SupportSlaSettings.NEW_HOURS)).thenReturn(read(24));
        when(settings.get(SupportSlaSettings.NEW_WARN_HOURS)).thenReturn(read(18));
        when(settings.get(SupportSlaSettings.IN_PROGRESS_DAYS)).thenReturn(read(5));
        when(settings.get(SupportSlaSettings.IN_PROGRESS_WARN_DAYS)).thenReturn(read(3));
    }

    @Test
    void nameAndIntervalComeFromJobDefinition() {
        assertThat(job.name()).isEqualTo("support.sla-sweep");
        assertThat(job.interval()).isEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void disabledSweepStillPrunesOldClaimsAndDoesNothingElse() {
        when(settings.get(SupportSlaSettings.ALERTS_ENABLED)).thenReturn(read(false));
        when(alerts.pruneBefore(NOW.minus(SlaSweepJob.CLAIM_RETENTION))).thenReturn(7);

        job.run();

        verify(alerts).pruneBefore(NOW.minus(SlaSweepJob.CLAIM_RETENTION));
        verify(alerts, never()).candidates(any(), anyInt());
        verifyNoInteractions(permissions, events);
    }

    @Test
    void emptyCandidatesDoesNotQueryHolders() {
        when(settings.get(SupportSlaSettings.ALERTS_ENABLED)).thenReturn(read(true));
        when(alerts.candidates(any(), anyInt())).thenReturn(List.of());

        job.run();

        verifyNoInteractions(permissions, events);
    }

    @Test
    void sweepCoversAlertedAlreadyAlertedStateChangedNoRecipientStaleAndFailedOutcomes() {
        when(settings.get(SupportSlaSettings.ALERTS_ENABLED)).thenReturn(read(true));
        UUID holder = UUID.randomUUID();
        UUID assignee = UUID.randomUUID();
        when(permissions.holders(Permission.SUPPORT_TICKET_VIEW))
                .thenReturn(List.of(new AdminAssignee(holder, "h@example.com", "Holder")));
        when(permissions.holds(assignee, Permission.SUPPORT_TICKET_VIEW)).thenReturn(true);

        SlaRow staleRow = new SlaRow(UUID.randomUUID(), 1L, "Stale", RequestStatus.NEW, null,
                NOW.minus(Duration.ofHours(60)));
        SlaRow alertedRow = new SlaRow(UUID.randomUUID(), 2L, "Alerted", RequestStatus.IN_PROGRESS, assignee,
                NOW.minus(Duration.ofDays(4)));
        SlaRow alreadyAlertedRow = new SlaRow(UUID.randomUUID(), 3L, "Already", RequestStatus.NEW, null,
                NOW.minus(Duration.ofHours(20)));
        SlaRow stateChangedRow = new SlaRow(UUID.randomUUID(), 4L, "Changed", RequestStatus.NEW, null,
                NOW.minus(Duration.ofHours(20)));
        SlaRow failedRow = new SlaRow(UUID.randomUUID(), 5L, "Failed", RequestStatus.NEW, null,
                NOW.minus(Duration.ofHours(20)));

        when(alerts.candidates(any(), anyInt()))
                .thenReturn(List.of(staleRow, alertedRow, alreadyAlertedRow, stateChangedRow, failedRow));

        when(alerts.claim(alertedRow.id(), List.of(SlaLevel.DUE_SOON), alertedRow.lastActivityAt(), assignee))
                .thenReturn(List.of(SlaLevel.DUE_SOON));
        when(alerts.lockUnchanged(alertedRow)).thenReturn(Optional.of(alertedRow));

        when(alerts.claim(alreadyAlertedRow.id(), List.of(SlaLevel.DUE_SOON), alreadyAlertedRow.lastActivityAt(), null))
                .thenReturn(List.of());

        when(alerts.claim(stateChangedRow.id(), List.of(SlaLevel.DUE_SOON), stateChangedRow.lastActivityAt(), null))
                .thenReturn(List.of(SlaLevel.DUE_SOON));
        when(alerts.lockUnchanged(stateChangedRow)).thenReturn(Optional.empty());

        when(alerts.claim(failedRow.id(), List.of(SlaLevel.DUE_SOON), failedRow.lastActivityAt(), null))
                .thenThrow(new IllegalStateException("db error"));

        job.run();

        verify(events, times(1)).publishEvent(any(NotificationRequested.class));
        verify(permissions).holds(assignee, Permission.SUPPORT_TICKET_VIEW);
    }

    @Test
    void noRecipientMarksRollbackAndPublishesNothing() {
        when(settings.get(SupportSlaSettings.ALERTS_ENABLED)).thenReturn(read(true));
        when(permissions.holders(Permission.SUPPORT_TICKET_VIEW)).thenReturn(List.of());

        SlaRow row = new SlaRow(UUID.randomUUID(), 6L, "No recipient", RequestStatus.NEW, null,
                NOW.minus(Duration.ofHours(25)));
        when(alerts.candidates(any(), anyInt())).thenReturn(List.of(row));
        when(alerts.claim(row.id(), List.of(SlaLevel.DUE_SOON, SlaLevel.OVERDUE), row.lastActivityAt(), null))
                .thenReturn(List.of(SlaLevel.DUE_SOON, SlaLevel.OVERDUE));
        when(alerts.lockUnchanged(row)).thenReturn(Optional.of(row));

        SimpleTransactionStatus txStatus = new SimpleTransactionStatus();
        when(txManager.getTransaction(any())).thenReturn(txStatus);

        job.run();

        assertThat(txStatus.isRollbackOnly()).isTrue();
        verifyNoInteractions(events);
    }

    private static <T> SettingRead<T> read(T value) {
        return new SettingRead<>(value, value, SettingSource.STORED);
    }
}
