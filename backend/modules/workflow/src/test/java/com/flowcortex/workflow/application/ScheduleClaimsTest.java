package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.application.ScheduleClaims.Claimed;
import com.flowcortex.workflow.application.ScheduleFireErrors.Described;
import com.flowcortex.workflow.application.ScheduleRefusals.Outcome;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

/** The outcome writes share one transaction: a bell that cannot be published rolls the writes back with it. */
class ScheduleClaimsTest {

    private final Instant now = Instant.parse("2026-12-06T10:00:00Z");
    private final WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);
    private final ScheduleFireRepository fires = mock(ScheduleFireRepository.class);
    private final ScheduleFires scheduleFires = mock(ScheduleFires.class);
    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus status = mock(TransactionStatus.class);
    private final UUID owner = UUID.randomUUID();
    private final WorkflowSchedule row = ScheduleRows.daily(owner, now.minusSeconds(60));

    private ScheduleClaims claims() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);
        when(workflows.findById(any())).thenReturn(Optional.empty());
        return new ScheduleClaims(schedules, fires, scheduleFires, workflows, events, transactionManager);
    }

    private Claimed claimed() {
        return new Claimed(UUID.randomUUID(), ScheduleRequestKeys.scheduled(row.getId(), row.getNextRunAt()),
                Instant.parse("2026-12-07T08:00:00Z"));
    }

    private static Outcome pausing() {
        return ScheduleRefusals.classify(new NotFoundException(new LocalizedMessage("workflow.notFound", "x")));
    }

    @Test
    void aBellFailureRollsTheFailedFireAndThePauseBack() {
        ScheduleClaims claims = claims();
        Claimed claimed = claimed();
        when(schedules.pauseRefused(eq(row.getId()), eq(claimed.next()), anyString(), eq(now))).thenReturn(1);
        org.mockito.Mockito.doThrow(new IllegalStateException("bell down")).when(events)
                .publishEvent(any(NotificationRequested.class));
        Described failure = new Described("WORKFLOW_NOT_FOUND", "workflow.notFound", java.util.List.of("x"));

        assertThatThrownBy(() -> claims.refused(row, claimed, pausing(), failure, now))
                .isInstanceOf(IllegalStateException.class);

        verify(transactionManager).rollback(status);
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void aRefusalThatPausesCommitsTheFailedFireThePauseAndTheBellTogether() {
        ScheduleClaims claims = claims();
        Claimed claimed = claimed();
        when(schedules.pauseRefused(eq(row.getId()), eq(claimed.next()), anyString(), eq(now))).thenReturn(1);
        Described failure = new Described("WORKFLOW_NOT_FOUND", "workflow.notFound", java.util.List.of("x"));

        boolean paused = claims.refused(row, claimed, pausing(), failure, now);

        assertThat(paused).isTrue();
        verify(scheduleFires).markFailed(claimed.fireId(), failure);
        verify(events).publishEvent(any(NotificationRequested.class));
        verify(transactionManager).commit(status);
    }

    @Test
    void aMemberEditBetweenClaimAndPauseKeepsTheScheduleAndRingsNoBell() {
        ScheduleClaims claims = claims();
        Claimed claimed = claimed();
        when(schedules.pauseRefused(eq(row.getId()), eq(claimed.next()), anyString(), eq(now))).thenReturn(0);
        Described failure = new Described("WORKFLOW_NOT_FOUND", "workflow.notFound", java.util.List.of("x"));

        boolean paused = claims.refused(row, claimed, pausing(), failure, now);

        assertThat(paused).isFalse();
        verify(scheduleFires).markFailed(claimed.fireId(), failure);
        verify(events, never()).publishEvent(any(NotificationRequested.class));
    }

    @Test
    void aRuleInvalidPauseRingsOneBellWhenAsked() {
        ScheduleClaims claims = claims();
        when(schedules.pauseRefused(eq(row.getId()), eq(row.getNextRunAt()), eq("ruleInvalid"), eq(now)))
                .thenReturn(1);

        assertThat(claims.pauseRuleInvalid(row, true, now)).isTrue();

        verify(events).publishEvent(any(NotificationRequested.class));
    }

    @Test
    void aRuleInvalidPauseOfAnInactiveOwnerRingsNoBell() {
        ScheduleClaims claims = claims();
        when(schedules.pauseRefused(eq(row.getId()), eq(row.getNextRunAt()), eq("ruleInvalid"), eq(now)))
                .thenReturn(1);

        assertThat(claims.pauseRuleInvalid(row, false, now)).isTrue();

        verify(events, never()).publishEvent(any(NotificationRequested.class));
    }

    @Test
    void aRuleInvalidPauseLosesToAMemberEdit() {
        ScheduleClaims claims = claims();
        when(schedules.pauseRefused(eq(row.getId()), eq(row.getNextRunAt()), eq("ruleInvalid"), eq(now)))
                .thenReturn(0);

        assertThat(claims.pauseRuleInvalid(row, true, now)).isFalse();

        verify(events, never()).publishEvent(any(NotificationRequested.class));
    }
}
