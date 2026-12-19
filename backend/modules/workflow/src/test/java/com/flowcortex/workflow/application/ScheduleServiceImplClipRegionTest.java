package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.workflow.api.ClipRegionBlockedException;
import com.flowcortex.workflow.api.schedule.ScheduleFrequency;
import com.flowcortex.workflow.api.schedule.SetSchedule;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;

/** Saving or enabling a schedule applies the clip region block to the request; pausing never does. */
class ScheduleServiceImplClipRegionTest {

    private static final Instant NOW = Instant.parse("2026-12-18T00:00:00Z");

    private final UUID caller = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);
    private final WorkflowRepository workflows = mock(WorkflowRepository.class);
    private final ServedDefinitions servedDefinitions = mock(ServedDefinitions.class);
    private final RunStartGuards guards = mock(RunStartGuards.class);
    private final ScheduleServiceImpl service = new ScheduleServiceImpl(schedules, mock(ScheduleFireRepository.class),
            mock(ScheduleFires.class), workflows, servedDefinitions,
            new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC()),
            guards, mock(MessageSource.class), mock(RequestLocale.class), Clock.fixed(NOW, ZoneOffset.UTC), true);

    private List<WorkflowStep> servedSteps() {
        Workflow workflow = mock(Workflow.class);
        when(workflows.findVisibleTo(workflowId, caller)).thenReturn(Optional.of(workflow));
        WorkflowStep first = mock(WorkflowStep.class);
        when(first.getType()).thenReturn("echo");
        List<WorkflowStep> steps = List.of(first);
        when(servedDefinitions.stepsFor(workflow, caller)).thenReturn(steps);
        return steps;
    }

    private static SetSchedule daily(boolean active) {
        return new SetSchedule(ScheduleFrequency.DAILY, null, null, LocalTime.of(8, 0), "Asia/Ho_Chi_Minh", active,
                "hello", false);
    }

    @Test
    void savingAnActiveScheduleFromABlockedRegionIsRefusedAndWritesNothing() {
        List<WorkflowStep> steps = servedSteps();
        doThrow(new ClipRegionBlockedException()).when(guards).checkRegion(caller, steps);

        assertThatThrownBy(() -> service.set(caller, workflowId, daily(true)))
                .isInstanceOf(ClipRegionBlockedException.class);

        verify(schedules, never()).upsert(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(),
                any(), any(), anyBoolean(), any());
    }

    @Test
    void savingAnInactiveScheduleFromABlockedRegionIsAllowed() {
        servedSteps();
        WorkflowSchedule saved = row();
        when(schedules.upsert(any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(),
                anyBoolean(), any())).thenReturn(saved);

        assertThat(service.set(caller, workflowId, daily(false))).isNotNull();

        verify(guards, never()).checkRegion(any(), any());
    }

    @Test
    void enablingAPausedScheduleFromABlockedRegionIsRefusedAndStaysPaused() {
        List<WorkflowStep> steps = servedSteps();
        WorkflowSchedule paused = mock(WorkflowSchedule.class);
        when(paused.isActive()).thenReturn(false);
        when(schedules.findByOwnerIdAndWorkflowId(caller, workflowId)).thenReturn(Optional.of(paused));
        doThrow(new ClipRegionBlockedException()).when(guards).checkRegion(caller, steps);

        assertThatThrownBy(() -> service.resume(caller, workflowId)).isInstanceOf(ClipRegionBlockedException.class);

        verify(schedules, never()).resume(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void pausingNeverAppliesTheRegionBlock() {
        WorkflowSchedule existing = row();
        when(schedules.findByOwnerIdAndWorkflowId(caller, workflowId)).thenReturn(Optional.of(existing));

        assertThat(service.pause(caller, workflowId)).isNotNull();

        verify(guards, never()).checkRegion(any(), any());
    }

    private static WorkflowSchedule row() {
        WorkflowSchedule row = mock(WorkflowSchedule.class);
        when(row.getFrequency()).thenReturn("daily");
        when(row.getDayOfWeek()).thenReturn(null);
        when(row.getDayOfMonth()).thenReturn(null);
        when(row.getLocalTime()).thenReturn(LocalTime.of(8, 0));
        when(row.getTimeZone()).thenReturn("Asia/Ho_Chi_Minh");
        return row;
    }

    private static boolean anyBoolean() {
        return org.mockito.ArgumentMatchers.anyBoolean();
    }
}
