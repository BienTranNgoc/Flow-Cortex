package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.BackgroundWorkGate;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.application.ScheduleClaims.Claimed;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The pass over mocked collaborators: ordering, isolation and the bounds. The SQL is covered by the ITs. */
class ScheduleTickTest {

    private final Instant now = Instant.parse("2026-12-06T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);
    private final ScheduleFireRepository fires = mock(ScheduleFireRepository.class);
    private final ScheduleClaims claims = mock(ScheduleClaims.class);
    private final BackgroundWorkGate gate = mock(BackgroundWorkGate.class);
    private final WorkflowRunService runs = mock(WorkflowRunService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final UUID owner = UUID.randomUUID();

    private ScheduleTick tick() {
        return new ScheduleTick(schedules, fires, claims, gate, runs, new ScheduleTelemetry(registry), clock);
    }

    private double fired(String outcome, String reason) {
        return registry.find("workflow.schedule.fire").tag("outcome", outcome).tag("reason", reason).counter() == null
                ? 0 : registry.get("workflow.schedule.fire").tag("outcome", outcome).tag("reason", reason).counter()
                        .count();
    }

    private double passes(String result) {
        return registry.get("workflow.schedule.tick.passes").tag("result", result).counter().count();
    }

    private WorkflowSchedule due() {
        return ScheduleRows.daily(owner, now.minusSeconds(120));
    }

    private Claimed claimed(WorkflowSchedule row) {
        return new Claimed(UUID.randomUUID(), ScheduleRequestKeys.scheduled(row.getId(), row.getNextRunAt()),
                Instant.parse("2026-12-07T08:00:00Z"));
    }

    @Test
    void aClaimableRowStartsOneRunAsItsOwnerUnderTheSlotKey() {
        WorkflowSchedule row = due();
        Claimed claimed = claimed(row);
        when(schedules.findDue(any(), eq(ScheduleTick.BATCH))).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(eq(row), eq(Instant.parse("2026-12-07T08:00:00Z")), any())).thenReturn(Optional.of(claimed));

        tick().pass();

        verify(runs).startRun(owner, row.getWorkflowId(), "hello", null, null, null, false, claimed.requestKey());
        verify(claims).started(claimed.fireId());
        assertThat(fired("started", "none")).isEqualTo(1.0);
        assertThat(passes("ok")).isEqualTo(1.0);
    }

    @Test
    void theStuckFireSweepRunsBeforeTheScan() {
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of());

        tick().pass();

        verify(fires).healStarted();
        verify(claims).failInterrupted(now.minus(ScheduleTick.STALE_AFTER));
    }

    @Test
    void aLostClaimStartsNothing() {
        WorkflowSchedule row = due();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.empty());

        tick().pass();

        verify(runs, never()).startRun(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        assertThat(fired("lost", "none")).isEqualTo(1.0);
    }

    @Test
    void aRefusalThatPausesIsRecordedAndCountedAsPaused() {
        WorkflowSchedule row = due();
        Claimed claimed = claimed(row);
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.of(claimed));
        when(runs.startRun(any(), any(), any(), isNull(), isNull(), isNull(), anyBoolean(), any()))
                .thenThrow(new NotFoundException(new LocalizedMessage("workflow.notFound", "x")));
        when(claims.refused(eq(row), eq(claimed), any(), any(), any())).thenReturn(true);

        tick().pass();

        assertThat(fired("paused", "workflowUnavailable")).isEqualTo(1.0);
        verify(claims, never()).started(any());
    }

    @Test
    void aKeptRefusalIsCountedAsRefused() {
        WorkflowSchedule row = due();
        Claimed claimed = claimed(row);
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.of(claimed));
        when(runs.startRun(any(), any(), any(), isNull(), isNull(), isNull(), anyBoolean(), any()))
                .thenThrow(new com.flowcortex.credit.api.InsufficientCreditsException(0, 10));

        tick().pass();

        assertThat(fired("refused", "insufficient_credits")).isEqualTo(1.0);
    }

    @Test
    void anUnexpectedFailureIsCountedAsError() {
        WorkflowSchedule row = due();
        Claimed claimed = claimed(row);
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.of(claimed));
        when(runs.startRun(any(), any(), any(), isNull(), isNull(), isNull(), anyBoolean(), any()))
                .thenThrow(new IllegalStateException("boom"));

        tick().pass();

        assertThat(fired("error", "none")).isEqualTo(1.0);
    }

    @Test
    void aSuspendedOwnerMovesTheCursorAndStartsNothing() {
        WorkflowSchedule row = due();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of());
        when(claims.advance(eq(row), any(), any())).thenReturn(true);

        tick().pass();

        verify(claims, never()).claim(any(), any(), any());
        verify(runs, never()).startRun(any(), any(), any(), any(), any(), any(), anyBoolean(), any());
        assertThat(fired("skipped", "inactive_owner")).isEqualTo(1.0);
    }

    @Test
    void aGateFailureEndsThePassInErrorWithoutTouchingTheBatch() {
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(due()));
        when(gate.allowed(any())).thenThrow(new IllegalStateException("db down"));

        tick().pass();

        verify(claims, never()).claim(any(), any(), any());
        verify(claims, never()).advance(any(), any(), any());
        assertThat(passes("error")).isEqualTo(1.0);
    }

    @Test
    void oneThrowingRowDoesNotStopTheOthers() {
        WorkflowSchedule bad = due();
        WorkflowSchedule good = due();
        Claimed claimed = claimed(good);
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(bad, good));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(eq(bad), any(), any())).thenThrow(new IllegalStateException("claim failed"));
        when(claims.claim(eq(good), any(), any())).thenReturn(Optional.of(claimed));

        tick().pass();

        assertThat(fired("error", "none")).isEqualTo(1.0);
        assertThat(fired("started", "none")).isEqualTo(1.0);
    }

    @Test
    void aRowIsHandledOnlyOncePerPass() {
        WorkflowSchedule row = due();
        when(schedules.findDue(any(), eq(1))).thenReturn(List.of(row));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.empty());
        ScheduleTick small = new ScheduleTick(schedules, fires, claims, gate, runs, new ScheduleTelemetry(registry),
                clock, 1, 10, Duration.ofMinutes(4));

        small.pass();

        verify(claims, times(1)).claim(any(), any(), any());
    }

    @Test
    void theRowCapEndsThePassAndTheRestStayDue() {
        List<WorkflowSchedule> page = List.of(due(), due(), due());
        when(schedules.findDue(any(), eq(3))).thenReturn(page);
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.empty());
        ScheduleTick capped = new ScheduleTick(schedules, fires, claims, gate, runs, new ScheduleTelemetry(registry),
                clock, 3, 2, Duration.ofMinutes(4));

        capped.pass();

        verify(claims, times(2)).claim(any(), any(), any());
    }

    @Test
    void aSpentBudgetStopsBetweenRows() {
        Clock spent = mock(Clock.class);
        // The first reads (begin, sweep, scan check, batch time) are inside the budget, every later read is past it.
        when(spent.instant()).thenReturn(now, now, now, now, now.plus(Duration.ofMinutes(5)));
        when(spent.getZone()).thenReturn(ZoneOffset.UTC);
        WorkflowSchedule first = due();
        WorkflowSchedule second = due();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(first, second));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.claim(any(), any(), any())).thenReturn(Optional.empty());
        ScheduleTick budgeted = new ScheduleTick(schedules, fires, claims, gate, runs,
                new ScheduleTelemetry(registry), spent, 200, 1000, Duration.ofMinutes(4));

        budgeted.pass();

        verify(claims, times(1)).claim(any(), any(), any());
    }

    private WorkflowSchedule invalidRule() {
        return ScheduleRows.row(UUID.randomUUID(), owner, "daily", null, null, java.time.LocalTime.of(8, 0),
                "Mars/Olympus", now.minusSeconds(60));
    }

    @Test
    void aRuleThatCannotBeComputedPausesRuleInvalidWithABellAndTheNextRowIsHandled() {
        WorkflowSchedule bad = invalidRule();
        WorkflowSchedule good = due();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(bad, good));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.pauseRuleInvalid(eq(bad), eq(true), any())).thenReturn(true);
        when(claims.claim(eq(good), any(), any())).thenReturn(Optional.of(claimed(good)));

        tick().pass();

        verify(claims, never()).claim(eq(bad), any(), any());
        assertThat(fired("paused", "ruleInvalid")).isEqualTo(1.0);
        assertThat(fired("started", "none")).isEqualTo(1.0);
    }

    @Test
    void aRuleInvalidPauseThatLostToAMemberEditIsCountedLost() {
        WorkflowSchedule bad = invalidRule();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(bad));
        when(gate.allowed(any())).thenReturn(Set.of(owner));
        when(claims.pauseRuleInvalid(eq(bad), eq(true), any())).thenReturn(false);

        tick().pass();

        assertThat(fired("lost", "none")).isEqualTo(1.0);
        assertThat(fired("paused", "ruleInvalid")).isZero();
    }

    @Test
    void anInactiveOwnerWithAnUncomputableRuleIsPausedWithoutABellInsteadOfStayingDue() {
        WorkflowSchedule bad = invalidRule();
        when(schedules.findDue(any(), anyInt())).thenReturn(List.of(bad));
        when(gate.allowed(any())).thenReturn(Set.of());
        when(claims.pauseRuleInvalid(eq(bad), eq(false), any())).thenReturn(true);

        tick().pass();

        verify(claims, never()).advance(any(), any(), any());
        verify(claims, never()).claim(any(), any(), any());
        assertThat(fired("paused", "ruleInvalid")).isEqualTo(1.0);
    }

    @Test
    void aQuietPassLogsAtDebugAndABusyPassLogsTheDocumentedFieldsAtInfo() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(ScheduleTick.class);
        ch.qos.logback.classic.Level before = logger.getLevel();
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(ch.qos.logback.classic.Level.DEBUG);
        try {
            when(schedules.findDue(any(), anyInt())).thenReturn(List.of());
            tick().pass();

            WorkflowSchedule row = due();
            when(schedules.findDue(any(), anyInt())).thenReturn(List.of(row));
            when(gate.allowed(any())).thenReturn(Set.of(owner));
            when(claims.claim(any(), any(), any())).thenReturn(Optional.of(claimed(row)));
            tick().pass();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }

        assertThat(appender.list).extracting(ch.qos.logback.classic.spi.ILoggingEvent::getLevel)
                .containsExactly(ch.qos.logback.classic.Level.DEBUG, ch.qos.logback.classic.Level.INFO);
        assertThat(appender.list.getLast().getFormattedMessage()).matches("schedule\\.tick due=1 started=1 refused=0 "
                + "paused=0 skipped=0 lost=0 error=0 overdue=\\d+ ms=\\d+");
    }

    private static int anyInt() {
        return org.mockito.ArgumentMatchers.anyInt();
    }
}
