package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.runhistory.RunExport;
import com.flowcortex.workflow.api.runhistory.RunHistoryFilter;
import com.flowcortex.workflow.api.runhistory.RunHistoryItem;
import com.flowcortex.workflow.api.runhistory.RunHistoryPatch;
import com.flowcortex.workflow.api.runhistory.RunTrayView;
import com.flowcortex.workflow.api.runhistory.UsageSummaryView;
import com.flowcortex.workflow.api.runhistory.WorkflowOption;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunHistoryRow;
import com.flowcortex.workflow.infrastructure.RunUsageRow;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowChoice;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class RunHistoryServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowRunRepository runs;
    private WorkflowRepository workflows;
    private CreditAccounts credits;
    private RunHistoryServiceImpl service;

    private final UUID userId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        runs = mock(WorkflowRunRepository.class);
        workflows = mock(WorkflowRepository.class);
        credits = mock(CreditAccounts.class);
        service = new RunHistoryServiceImpl(runs, workflows, credits, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private WorkflowRun mockRun(UUID runId, RunStatus status, Instant startedAt, Instant finishedAt) {
        WorkflowRun run = mock(WorkflowRun.class);
        when(run.getId()).thenReturn(runId);
        when(run.getWorkflowId()).thenReturn(workflowId);
        when(run.getTitle()).thenReturn("Title");
        when(run.getStatus()).thenReturn(status);
        when(run.isFavorite()).thenReturn(true);
        when(run.getStartedAt()).thenReturn(startedAt);
        when(run.getFinishedAt()).thenReturn(finishedAt);
        when(run.getErrorMessage()).thenReturn(null);
        return run;
    }

    @Test
    void listAndExportHandleStatusFilterAndCreditsOnOrOff() {
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        WorkflowRun finished = mockRun(run1, RunStatus.COMPLETED, NOW.minusSeconds(12), NOW);
        WorkflowRun running = mockRun(run2, RunStatus.RUNNING, NOW.minusSeconds(5), null);

        RunHistoryFilter filter = new RunHistoryFilter("completed", workflowId, NOW.minusSeconds(60), NOW, true);
        when(runs.findHistory(userId, RunStatus.COMPLETED, workflowId, filter.from(), filter.to(), true,
                PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(
                        new RunHistoryRow(finished, "WF1"),
                        new RunHistoryRow(running, "WF2"))));
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRuns(List.of(run1, run2))).thenReturn(Map.of(run1, 42L));

        PageView<RunHistoryItem> page = service.list(userId, filter, 0, 10);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).durationSeconds()).isEqualTo(12L);
        assertThat(page.items().get(0).creditsCharged()).isEqualTo(42L);
        assertThat(page.items().get(1).durationSeconds()).isNull();
        assertThat(page.items().get(1).creditsCharged()).isEqualTo(0L);

        RunHistoryFilter noStatus = new RunHistoryFilter(null, null, null, null, false);
        when(runs.findHistory(userId, null, null, null, null, false,
                PageRequest.of(0, RunHistoryServiceImpl.EXPORT_CAP)))
                .thenReturn(new PageImpl<>(List.of(new RunHistoryRow(finished, "WF1"))));
        when(credits.enabled()).thenReturn(false);

        RunExport export = service.export(userId, noStatus);
        assertThat(export.total()).isEqualTo(1L);
        assertThat(export.items().get(0).creditsCharged()).isNull();
    }

    @Test
    void workflowsReturnsMappedChoices() {
        when(runs.findHistoryWorkflows(userId, PageRequest.of(0, RunHistoryServiceImpl.WORKFLOW_OPTIONS_CAP)))
                .thenReturn(List.of(new WorkflowChoice(workflowId, "Alpha")));
        List<WorkflowOption> options = service.workflows(userId);
        assertThat(options).containsExactly(new WorkflowOption(workflowId, "Alpha"));
    }

    @Test
    void updateRenamesFavoritesAndHandlesMissingAndDisabledCredits() {
        UUID runId = UUID.randomUUID();
        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(userId, runId, new RunHistoryPatch(true, "x", null)))
                .isInstanceOf(NotFoundException.class);

        WorkflowRun run = mockRun(runId, RunStatus.COMPLETED, NOW.minusSeconds(10), NOW);
        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.of(run));
        Workflow wf = mock(Workflow.class);
        when(wf.getName()).thenReturn("WF");
        when(workflows.findById(workflowId)).thenReturn(Optional.of(wf));
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRun(runId)).thenReturn(15L);

        RunHistoryItem updated = service.update(userId, runId, new RunHistoryPatch(true, "  New Name  ", Boolean.TRUE));
        verify(run).rename("New Name");
        verify(run).setFavorite(true);
        assertThat(updated.workflowName()).isEqualTo("WF");
        assertThat(updated.creditsCharged()).isEqualTo(15L);

        when(workflows.findById(workflowId)).thenReturn(Optional.empty());
        when(credits.enabled()).thenReturn(false);
        RunHistoryItem unchanged = service.update(userId, runId, new RunHistoryPatch(false, null, null));
        verify(run, never()).setFavorite(false);
        assertThat(unchanged.workflowName()).isEmpty();
        assertThat(unchanged.creditsCharged()).isNull();
    }

    @Test
    void deleteHandlesSoftDeleteMissingRunAndStillActiveConflict() {
        UUID runId = UUID.randomUUID();
        when(runs.softDelete(runId, userId, NOW)).thenReturn(1);
        service.delete(userId, runId);
        verify(runs).lockById(runId);

        when(runs.softDelete(runId, userId, NOW)).thenReturn(0);
        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(userId, runId)).isInstanceOf(NotFoundException.class);

        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.of(mock(WorkflowRun.class)));
        assertThatThrownBy(() -> service.delete(userId, runId)).isInstanceOf(ConflictException.class);
    }

    @Test
    void aFilmRunCannotBeDeletedFromTheHistory() {
        UUID runId = UUID.randomUUID();
        WorkflowRun film = mock(WorkflowRun.class);
        when(film.getWorkflowId()).thenReturn(com.flowcortex.workflow.api.FilmWorkflow.ID);
        when(runs.findByIdAndOwnerId(runId, userId)).thenReturn(Optional.of(film));

        assertThatThrownBy(() -> service.delete(userId, runId))
                .isInstanceOf(com.flowcortex.shared.web.LocalizedStatusException.class);

        verify(runs, never()).softDelete(any(), any(), any());
    }

    @Test
    void usageSummaryAndTrayWorkWithCreditsEnabledAndDisabled() {
        UUID runId = UUID.randomUUID();
        when(runs.findUsageRows(eq(userId), any(Instant.class)))
                .thenReturn(List.of(new RunUsageRow(runId, workflowId, "WF", RunStatus.COMPLETED, NOW)));
        when(credits.enabled()).thenReturn(true);
        when(credits.chargedForRunsOf(eq(userId), any(Instant.class))).thenReturn(Map.of(runId, 20L));
        when(credits.balance(userId)).thenReturn(100L);

        UsageSummaryView summaryOn = service.usageSummary(userId, 7, 5);
        assertThat(summaryOn.balance()).isEqualTo(100L);
        assertThat(summaryOn.creditsSpent()).isEqualTo(20L);

        when(credits.enabled()).thenReturn(false);
        UsageSummaryView summaryOff = service.usageSummary(userId, 7, 5);
        assertThat(summaryOff.balance()).isNull();
        assertThat(summaryOff.creditsSpent()).isNull();

        WorkflowRun activeRun = mockRun(UUID.randomUUID(), RunStatus.RUNNING, NOW, null);
        WorkflowRun recentRun = mockRun(UUID.randomUUID(), RunStatus.COMPLETED, NOW.minusSeconds(30), NOW);
        when(runs.findTrayActive(userId, PageRequest.of(0, RunHistoryServiceImpl.TRAY_ACTIVE_CAP)))
                .thenReturn(List.of(new RunHistoryRow(activeRun, "ActiveWF")));
        when(runs.findTrayRecent(userId, NOW.minus(RunHistoryServiceImpl.TRAY_RECENT_WINDOW),
                PageRequest.of(0, RunHistoryServiceImpl.TRAY_RECENT_CAP)))
                .thenReturn(List.of(new RunHistoryRow(recentRun, "RecentWF")));

        RunTrayView tray = service.tray(userId);
        assertThat(tray.active()).hasSize(1);
        assertThat(tray.recent()).hasSize(1);
    }
}
