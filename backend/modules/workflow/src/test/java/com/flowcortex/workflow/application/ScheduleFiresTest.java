package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.application.ScheduleFireErrors.Described;
import com.flowcortex.workflow.domain.ScheduleFire;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class ScheduleFiresTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private ScheduleFireRepository fires;
    private WorkflowScheduleRepository schedules;
    private WorkflowRepository workflows;
    private WorkflowRunService runs;
    private ScheduleFires scheduleFires;

    private final UUID ownerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        fires = mock(ScheduleFireRepository.class);
        schedules = mock(WorkflowScheduleRepository.class);
        workflows = mock(WorkflowRepository.class);
        runs = mock(WorkflowRunService.class);
        scheduleFires = new ScheduleFires(fires, schedules, workflows, runs, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void recordInsertsOrThrowsWhenScheduleMissing() {
        UUID scheduleId = UUID.randomUUID();
        when(fires.recordForSchedule(any(), eq(scheduleId), eq(ownerId), eq(ScheduleFire.SCHEDULED), eq(NOW),
                anyString(), eq(NOW))).thenReturn(1);

        ScheduleFires.Recorded recorded = scheduleFires.record(ownerId, scheduleId, ScheduleFire.SCHEDULED, NOW);
        assertThat(recorded.requestKey()).isEqualTo("schedule:" + recorded.id());

        when(fires.recordForSchedule(any(), eq(scheduleId), eq(ownerId), eq(ScheduleFire.SCHEDULED), eq(NOW),
                anyString(), eq(NOW))).thenReturn(0);
        assertThatThrownBy(() -> scheduleFires.record(ownerId, scheduleId, ScheduleFire.SCHEDULED, NOW))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void markStartedAndMarkFailedDelegateAndRejectUnserializableArgs() {
        UUID fireId = UUID.randomUUID();
        scheduleFires.markStarted(fireId);
        verify(fires).markStarted(fireId);

        scheduleFires.markFailed(fireId, new Described("code", "key", List.of("a", 1)));
        verify(fires).markFailed(fireId, "code", "key", "[\"a\",1]");

        Object unserializable = new Object();
        assertThatThrownBy(() -> scheduleFires.markFailed(fireId, new Described("code", "key", List.of(unserializable))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void runNowThrowsWhenScheduleOrWorkflowMissing() {
        when(schedules.findByOwnerIdAndWorkflowId(ownerId, workflowId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> scheduleFires.runNow(ownerId, workflowId)).isInstanceOf(NotFoundException.class);

        WorkflowSchedule schedule = ScheduleRows.daily(ownerId, NOW);
        when(schedules.findByOwnerIdAndWorkflowId(ownerId, workflowId)).thenReturn(Optional.of(schedule));
        when(workflows.findVisibleTo(workflowId, ownerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> scheduleFires.runNow(ownerId, workflowId)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void runNowStartsRunAndHandlesMarkStartedAndMarkFailedErrors() {
        WorkflowSchedule schedule = ScheduleRows.daily(ownerId, NOW);
        ReflectionTestUtils.setField(schedule, "input", "prompt");
        ReflectionTestUtils.setField(schedule, "acknowledgeCost", true);
        when(schedules.findByOwnerIdAndWorkflowId(ownerId, workflowId)).thenReturn(Optional.of(schedule));
        when(workflows.findVisibleTo(workflowId, ownerId)).thenReturn(Optional.of(mock(Workflow.class)));
        when(fires.recordForSchedule(any(), eq(schedule.getId()), eq(ownerId), eq(ScheduleFire.MANUAL), eq(NOW),
                anyString(), eq(NOW))).thenReturn(1);

        RunView run = mock(RunView.class);
        when(runs.startRun(eq(ownerId), eq(workflowId), eq("prompt"), isNull(), isNull(), isNull(), eq(true),
                anyString())).thenReturn(run);
        assertThat(scheduleFires.runNow(ownerId, workflowId)).isSameAs(run);
        verify(fires).markStarted(any());

        doThrow(new RuntimeException("markStarted fail")).when(fires).markStarted(any());
        assertThat(scheduleFires.runNow(ownerId, workflowId)).isSameAs(run);

        ConflictException refusal = new ConflictException(new LocalizedMessage("run.conflict"));
        when(runs.startRun(eq(ownerId), eq(workflowId), eq("prompt"), isNull(), isNull(), isNull(), eq(true),
                anyString())).thenThrow(refusal);
        assertThatThrownBy(() -> scheduleFires.runNow(ownerId, workflowId)).isSameAs(refusal);
        verify(fires).markFailed(any(), anyString(), anyString(), anyString());

        RuntimeException recordingErr = new RuntimeException("db fail");
        doThrow(recordingErr).when(fires).markFailed(any(), anyString(), anyString(), anyString());
        ConflictException refusal2 = new ConflictException(new LocalizedMessage("run.conflict"));
        when(runs.startRun(eq(ownerId), eq(workflowId), eq("prompt"), isNull(), isNull(), isNull(), eq(true),
                anyString())).thenThrow(refusal2);
        assertThatThrownBy(() -> scheduleFires.runNow(ownerId, workflowId))
                .isSameAs(refusal2)
                .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(recordingErr));
    }
}
