package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.RequestLocale;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.schedule.ScheduleFireView;
import com.flowcortex.workflow.api.schedule.ScheduleFrequency;
import com.flowcortex.workflow.api.schedule.ScheduleView;
import com.flowcortex.workflow.api.schedule.SetSchedule;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.ScheduleFire;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.ScheduleFireRepository;
import com.flowcortex.workflow.infrastructure.ScheduleFireRow;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

class ScheduleServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowScheduleRepository schedules;
    private ScheduleFireRepository fires;
    private ScheduleFires scheduleFires;
    private WorkflowRepository workflows;
    private ServedDefinitions servedDefinitions;
    private StepExecutorRegistry registry;
    private RunStartGuards runStartGuards;
    private MessageSource messages;
    private RequestLocale requestLocale;
    private ScheduleServiceImpl service;

    private final UUID callerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        schedules = mock(WorkflowScheduleRepository.class);
        fires = mock(ScheduleFireRepository.class);
        scheduleFires = mock(ScheduleFires.class);
        workflows = mock(WorkflowRepository.class);
        servedDefinitions = mock(ServedDefinitions.class);
        registry = mock(StepExecutorRegistry.class);
        runStartGuards = mock(RunStartGuards.class);
        messages = mock(MessageSource.class);
        requestLocale = mock(RequestLocale.class);
        service = newService(true);
    }

    private ScheduleServiceImpl newService(boolean enabled) {
        return new ScheduleServiceImpl(schedules, fires, scheduleFires, workflows, servedDefinitions, registry,
                runStartGuards, messages, requestLocale, Clock.fixed(NOW, ZoneOffset.UTC), enabled);
    }

    private WorkflowSchedule scheduleRow(String frequency, Short dow, Short dom, String status, Instant nextRunAt) {
        WorkflowSchedule row = ScheduleRows.daily(callerId, nextRunAt);
        ReflectionTestUtils.setField(row, "workflowId", workflowId);
        ReflectionTestUtils.setField(row, "frequency", frequency);
        ReflectionTestUtils.setField(row, "dayOfWeek", dow);
        ReflectionTestUtils.setField(row, "dayOfMonth", dom);
        ReflectionTestUtils.setField(row, "status", status);
        return row;
    }

    private void stubStartableWorkflow() {
        Workflow wf = mock(Workflow.class);
        WorkflowStep step = mock(WorkflowStep.class);
        when(step.getType()).thenReturn("llm_text");
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(wf));
        when(servedDefinitions.stepsFor(wf, callerId)).thenReturn(List.of(step));
        when(registry.snapshotsRunInputs("llm_text")).thenReturn(false);
    }

    @Test
    void disabledFeatureRefusesAllOperations() {
        ScheduleServiceImpl off = newService(false);
        SetSchedule req = new SetSchedule(ScheduleFrequency.DAILY, null, null, LocalTime.of(9, 0), "UTC", true, "in",
                false);

        assertThatThrownBy(() -> off.set(callerId, workflowId, req))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> off.get(callerId, workflowId)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.list(callerId, "active", 0, 10)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.pause(callerId, workflowId)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.resume(callerId, workflowId)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.delete(callerId, workflowId)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.runNow(callerId, workflowId)).isInstanceOf(LocalizedStatusException.class);
        assertThatThrownBy(() -> off.history(callerId, workflowId, 0, 10))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void setHandlesDailyWeeklyMonthlyActiveAndInactive() {
        stubStartableWorkflow();

        WorkflowSchedule weeklyRow = scheduleRow("weekly", (short) 1, null, WorkflowSchedule.ACTIVE, NOW.plusSeconds(60));
        when(schedules.upsert(any(), eq(callerId), eq(workflowId), eq("weekly"), eq((short) 1), isNull(),
                eq(LocalTime.of(8, 30)), eq("UTC"), eq(true), any(Instant.class), eq("hi"), eq(true), eq(NOW)))
                .thenReturn(weeklyRow);

        ScheduleView weekly = service.set(callerId, workflowId,
                new SetSchedule(ScheduleFrequency.WEEKLY, DayOfWeek.MONDAY, 10, LocalTime.of(8, 30), "UTC", true, "hi",
                        true));
        assertThat(weekly.dayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(weekly.nextRunLocal()).isNotNull();

        WorkflowSchedule monthlyRow = scheduleRow("monthly", null, (short) 15, WorkflowSchedule.PAUSED, null);
        when(schedules.upsert(any(), eq(callerId), eq(workflowId), eq("monthly"), isNull(), eq((short) 15),
                eq(LocalTime.of(9, 0)), eq("UTC"), eq(false), isNull(), isNull(), eq(false), eq(NOW)))
                .thenReturn(monthlyRow);

        ScheduleView monthly = service.set(callerId, workflowId,
                new SetSchedule(ScheduleFrequency.MONTHLY, DayOfWeek.FRIDAY, 15, LocalTime.of(9, 0), "UTC", false, null,
                        false));
        assertThat(monthly.dayOfMonth()).isEqualTo(15);
        assertThat(monthly.nextRunLocal()).isNull();

        WorkflowSchedule weeklyNullDow = scheduleRow("weekly", null, null, WorkflowSchedule.PAUSED, null);
        when(schedules.upsert(any(), eq(callerId), eq(workflowId), eq("weekly"), isNull(), isNull(),
                eq(LocalTime.of(9, 0)), eq("UTC"), eq(false), isNull(), isNull(), eq(false), eq(NOW)))
                .thenReturn(weeklyNullDow);
        assertThat(service.set(callerId, workflowId,
                new SetSchedule(ScheduleFrequency.WEEKLY, null, null, LocalTime.of(9, 0), "UTC", false, null, false))
                .dayOfWeek()).isNull();
    }

    @Test
    void checkStartableRefusesAdVideoMissingWorkflowAndUploadStep() {
        SetSchedule req = new SetSchedule(ScheduleFrequency.DAILY, null, null, LocalTime.of(9, 0), "UTC", true, null,
                false);
        assertThatThrownBy(() -> service.set(callerId, AdVideoWorkflow.ID, req))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.set(callerId, workflowId, req))
                .isInstanceOf(NotFoundException.class);

        Workflow wf = mock(Workflow.class);
        WorkflowStep upload = mock(WorkflowStep.class);
        when(upload.getType()).thenReturn("ingest");
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(wf));
        when(servedDefinitions.stepsFor(wf, callerId)).thenReturn(List.of(upload));
        when(registry.snapshotsRunInputs("ingest")).thenReturn(true);
        assertThatThrownBy(() -> service.set(callerId, workflowId, req))
                .isInstanceOf(UnprocessableEntityException.class);

        when(servedDefinitions.stepsFor(wf, callerId)).thenReturn(List.of());
        WorkflowSchedule row = scheduleRow("daily", null, null, WorkflowSchedule.PAUSED, null);
        when(schedules.upsert(any(), any(), any(), anyString(), any(), any(), any(), anyString(), anyBoolean(),
                any(), any(), anyBoolean(), any())).thenReturn(row);
        service.set(callerId, workflowId, new SetSchedule(ScheduleFrequency.DAILY, null, null, LocalTime.of(9, 0),
                "UTC", false, null, false));
        verify(runStartGuards, never()).checkReadiness(any(), any(), any());
    }

    @Test
    void getPauseDeleteAndRunNowWorkAsExpected() {
        WorkflowSchedule row = scheduleRow("daily", null, null, WorkflowSchedule.PAUSED, null);
        when(schedules.findByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(Optional.of(row));

        assertThat(service.get(callerId, workflowId).workflowId()).isEqualTo(workflowId);
        assertThat(service.pause(callerId, workflowId).status()).isEqualTo(WorkflowSchedule.PAUSED);
        verify(schedules).pause(callerId, workflowId, NOW);

        when(schedules.findByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(callerId, workflowId)).isInstanceOf(NotFoundException.class);

        when(schedules.deleteByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(1);
        service.delete(callerId, workflowId);

        when(schedules.deleteByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(0);
        assertThatThrownBy(() -> service.delete(callerId, workflowId)).isInstanceOf(NotFoundException.class);

        RunView runView = mock(RunView.class);
        when(scheduleFires.runNow(callerId, workflowId)).thenReturn(runView);
        assertThat(service.runNow(callerId, workflowId)).isSameAs(runView);
    }

    @Test
    void resumeHandlesAlreadyActiveSuccessAndRetryExhaustion() {
        WorkflowSchedule active = scheduleRow("daily", null, null, WorkflowSchedule.ACTIVE, NOW.plusSeconds(60));
        when(schedules.findByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(Optional.of(active));
        assertThat(service.resume(callerId, workflowId).status()).isEqualTo(WorkflowSchedule.ACTIVE);

        stubStartableWorkflow();
        WorkflowSchedule paused = scheduleRow("daily", null, null, WorkflowSchedule.PAUSED, null);
        when(schedules.findByOwnerIdAndWorkflowId(callerId, workflowId))
                .thenReturn(Optional.of(paused), Optional.of(active));
        when(schedules.resume(eq(callerId), eq(workflowId), eq("daily"), isNull(), isNull(),
                eq(paused.getLocalTime()), eq("UTC"), any(Instant.class), eq(NOW))).thenReturn(1);
        assertThat(service.resume(callerId, workflowId).status()).isEqualTo(WorkflowSchedule.ACTIVE);

        when(schedules.findByOwnerIdAndWorkflowId(callerId, workflowId)).thenReturn(Optional.of(paused));
        when(schedules.resume(eq(callerId), eq(workflowId), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        assertThat(service.resume(callerId, workflowId).status()).isEqualTo(WorkflowSchedule.PAUSED);
    }

    @Test
    void historyMapsRunStatesMessagesMissingBundleAndInvalidJsonArgs() {
        when(requestLocale.current()).thenReturn(Locale.ENGLISH);

        ScheduleFire startedFire = mock(ScheduleFire.class);
        when(startedFire.getId()).thenReturn(UUID.randomUUID());
        when(startedFire.getTrigger()).thenReturn(ScheduleFire.SCHEDULED);
        when(startedFire.getScheduledAt()).thenReturn(NOW);
        when(startedFire.getStatus()).thenReturn(ScheduleFire.STARTED);
        when(startedFire.getCreatedAt()).thenReturn(NOW);

        ScheduleFire failedValidArgs = mock(ScheduleFire.class);
        when(failedValidArgs.getId()).thenReturn(UUID.randomUUID());
        when(failedValidArgs.getTrigger()).thenReturn(ScheduleFire.MANUAL);
        when(failedValidArgs.getScheduledAt()).thenReturn(NOW);
        when(failedValidArgs.getStatus()).thenReturn(ScheduleFire.FAILED);
        when(failedValidArgs.getErrorCode()).thenReturn("insufficientCredits");
        when(failedValidArgs.getErrorKey()).thenReturn("credit.insufficient");
        when(failedValidArgs.getErrorArgs()).thenReturn("[10, 5]");
        when(failedValidArgs.getCreatedAt()).thenReturn(NOW);

        ScheduleFire failedBadArgsAndMissingKey = mock(ScheduleFire.class);
        when(failedBadArgsAndMissingKey.getId()).thenReturn(UUID.randomUUID());
        when(failedBadArgsAndMissingKey.getTrigger()).thenReturn(ScheduleFire.SCHEDULED);
        when(failedBadArgsAndMissingKey.getScheduledAt()).thenReturn(NOW);
        when(failedBadArgsAndMissingKey.getStatus()).thenReturn(ScheduleFire.FAILED);
        when(failedBadArgsAndMissingKey.getErrorCode()).thenReturn("err");
        when(failedBadArgsAndMissingKey.getErrorKey()).thenReturn("unknown.key");
        when(failedBadArgsAndMissingKey.getErrorArgs()).thenReturn("not-json");
        when(failedBadArgsAndMissingKey.getCreatedAt()).thenReturn(NOW);

        ScheduleFireRow r1 = new ScheduleFireRow(startedFire, UUID.randomUUID(), RunStatus.COMPLETED, null);
        ScheduleFireRow r2 = new ScheduleFireRow(startedFire, UUID.randomUUID(), RunStatus.COMPLETED, NOW);
        ScheduleFireRow r3 = new ScheduleFireRow(failedValidArgs, null, null, null);
        ScheduleFireRow r4 = new ScheduleFireRow(failedBadArgsAndMissingKey, null, null, null);

        when(fires.findHistory(callerId, workflowId, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(r1, r2, r3, r4)));
        when(messages.getMessage(eq("credit.insufficient"), any(), eq(Locale.ENGLISH))).thenReturn("Not enough credits");
        when(messages.getMessage(eq("unknown.key"), any(), eq(Locale.ENGLISH)))
                .thenThrow(new NoSuchMessageException("unknown.key"));
        when(messages.getMessage(eq(ScheduleFireErrors.START_FAILED_KEY), any(), eq(Locale.ENGLISH)))
                .thenReturn("Start failed");

        PageView<ScheduleFireView> page = service.history(callerId, workflowId, 0, 10);
        assertThat(page.items()).hasSize(4);
        assertThat(page.items().get(0).runStatus()).isEqualTo("completed");
        assertThat(page.items().get(0).errorMessage()).isNull();
        assertThat(page.items().get(1).runId()).isNull();
        assertThat(page.items().get(2).errorMessage()).isEqualTo("Not enough credits");
        assertThat(page.items().get(3).errorMessage()).isEqualTo("Start failed");
    }
}
