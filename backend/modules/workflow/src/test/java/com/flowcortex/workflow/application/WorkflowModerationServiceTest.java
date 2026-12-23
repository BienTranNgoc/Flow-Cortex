package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.application.ModerationRules.Action;
import com.flowcortex.workflow.application.ModerationViews.HistoryEntry;
import com.flowcortex.workflow.application.ModerationViews.ModerationOutcome;
import com.flowcortex.workflow.application.ModerationViews.ReportDetailView;
import com.flowcortex.workflow.application.ModerationViews.ReportView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowModerationAction;
import com.flowcortex.workflow.domain.WorkflowModerationStatus;
import com.flowcortex.workflow.domain.WorkflowReport;
import com.flowcortex.workflow.infrastructure.WorkflowModerationActionRepository;
import com.flowcortex.workflow.infrastructure.WorkflowReportQueries;
import com.flowcortex.workflow.infrastructure.WorkflowReportQueries.ReportRow;
import com.flowcortex.workflow.infrastructure.WorkflowReportRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class WorkflowModerationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowRepository workflows;
    private WorkflowReportRepository reports;
    private WorkflowModerationActionRepository history;
    private WorkflowReportQueries queries;
    private UserDirectory userDirectory;
    private WorkflowModerationService service;

    private final UUID staffId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final UUID reportId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        workflows = mock(WorkflowRepository.class);
        reports = mock(WorkflowReportRepository.class);
        history = mock(WorkflowModerationActionRepository.class);
        queries = mock(WorkflowReportQueries.class);
        userDirectory = mock(UserDirectory.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        service = new WorkflowModerationService(workflows, reports, history, queries, userDirectory,
                Clock.fixed(NOW, ZoneOffset.UTC), txManager);
    }

    private ReportRow sampleRow(UUID id, UUID wfId, UUID reporterId, UUID ownerId, UUID reviewerId) {
        return new ReportRow(id, "spam", "details", "pending", null, reviewerId, null, "internal note", NOW,
                reporterId, wfId, "WF", "published", "public", "visible", false, ownerId);
    }

    @Test
    void actDirectUpdatesModerationStatusAndRecordsHistory() {
        Workflow wf = mock(Workflow.class);
        when(wf.getId()).thenReturn(workflowId);
        when(wf.getDeletedAt()).thenReturn(null);
        when(wf.getModerationStatus()).thenReturn(WorkflowModerationStatus.VISIBLE);
        when(workflows.findByIdForModeration(workflowId)).thenReturn(Optional.of(wf));

        ModerationOutcome outcome = service.actDirect(staffId, workflowId, Action.HIDE, "spam", "note");
        assertThat(outcome.workflowId()).isEqualTo(workflowId);
        assertThat(outcome.moderationStatus()).isEqualTo("hidden");
        verify(wf).moderate(WorkflowModerationStatus.HIDDEN);
        verify(history).save(any(WorkflowModerationAction.class));

        when(wf.getModerationStatus()).thenReturn(WorkflowModerationStatus.HIDDEN);
        ModerationOutcome noChange = service.actDirect(staffId, workflowId, Action.HIDE, "spam", null);
        assertThat(noChange.moderationStatus()).isEqualTo("hidden");
        verify(wf).moderate(WorkflowModerationStatus.HIDDEN);
    }

    @Test
    void actDirectRefusesMissingDeletedAndAdVideoWorkflows() {
        when(workflows.findByIdForModeration(workflowId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.actDirect(staffId, workflowId, Action.HIDE, "bad", null))
                .isInstanceOf(NotFoundException.class);

        Workflow deleted = mock(Workflow.class);
        when(deleted.getId()).thenReturn(workflowId);
        when(deleted.getDeletedAt()).thenReturn(NOW);
        when(workflows.findByIdForModeration(workflowId)).thenReturn(Optional.of(deleted));
        assertThatThrownBy(() -> service.actDirect(staffId, workflowId, Action.REMOVE, "bad", null))
                .isInstanceOf(NotFoundException.class);

        Workflow adVideo = mock(Workflow.class);
        when(adVideo.getId()).thenReturn(AdVideoWorkflow.ID);
        when(adVideo.getDeletedAt()).thenReturn(null);
        when(workflows.findByIdForModeration(AdVideoWorkflow.ID)).thenReturn(Optional.of(adVideo));
        assertThatThrownBy(() -> service.actDirect(staffId, AdVideoWorkflow.ID, Action.HIDE, "bad", null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void actOnReportDismissesResolvesAndHandlesMissingReport() {
        when(queries.find(reportId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.actOnReport(staffId, reportId, Action.DISMISS, null, "ok"))
                .isInstanceOf(NotFoundException.class);

        ReportRow row = sampleRow(reportId, workflowId, UUID.randomUUID(), UUID.randomUUID(), null);
        when(queries.find(reportId)).thenReturn(Optional.of(row));

        Workflow adVideo = mock(Workflow.class);
        when(adVideo.getId()).thenReturn(AdVideoWorkflow.ID);
        when(adVideo.getDeletedAt()).thenReturn(null);
        when(adVideo.getModerationStatus()).thenReturn(WorkflowModerationStatus.VISIBLE);
        when(workflows.findByIdForModeration(workflowId)).thenReturn(Optional.of(adVideo));
        when(reports.findByIdForUpdate(reportId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.actOnReport(staffId, reportId, Action.DISMISS, null, "note"))
                .isInstanceOf(NotFoundException.class);

        WorkflowReport report = mock(WorkflowReport.class);
        when(reports.findByIdForUpdate(reportId)).thenReturn(Optional.of(report));

        ModerationOutcome dismissed = service.actOnReport(staffId, reportId, Action.DISMISS, null, "note");
        assertThat(dismissed.moderationStatus()).isEqualTo("visible");
        verify(adVideo, never()).moderate(any());
        verify(report).review("dismissed", "dismiss", staffId, NOW, "note");

        Workflow wf = mock(Workflow.class);
        when(wf.getId()).thenReturn(workflowId);
        when(wf.getDeletedAt()).thenReturn(null);
        when(wf.getModerationStatus()).thenReturn(WorkflowModerationStatus.HIDDEN);
        when(workflows.findByIdForModeration(workflowId)).thenReturn(Optional.of(wf));

        ModerationOutcome restored = service.actOnReport(staffId, reportId, Action.RESTORE, "looks ok", null);
        assertThat(restored.moderationStatus()).isEqualTo("visible");
        verify(wf).moderate(WorkflowModerationStatus.VISIBLE);
    }

    @Test
    void listHandlesBlankQueryEmptyRowsAndHydratesPeople() {
        when(queries.page("pending", null, 10, 0L)).thenReturn(List.of());
        when(queries.count("pending", null)).thenReturn(0L);
        PageView<ReportView> empty = service.list("pending", "   ", 0, 10);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.total()).isZero();

        UUID reporter = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID reviewer = UUID.randomUUID();
        ReportRow r1 = sampleRow(UUID.randomUUID(), workflowId, reporter, owner, null);
        ReportRow r2 = sampleRow(UUID.randomUUID(), workflowId, reporter, owner, reviewer);

        when(queries.page(null, "test", 20, 20L)).thenReturn(List.of(r1, r2));
        when(queries.count(null, "test")).thenReturn(2L);
        when(userDirectory.findStoredNamesByIds(Set.of(reporter, owner, reviewer)))
                .thenReturn(Map.of(reporter, "Rep", owner, "Own", reviewer, "Rev"));
        when(userDirectory.findEmailsByIds(Set.of(reporter, owner)))
                .thenReturn(Map.of(reporter, "rep@x.test", owner, "own@x.test"));

        PageView<ReportView> page = service.list(null, "  test  ", 1, 20);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).reviewer()).isNull();
        assertThat(page.items().get(1).reviewer().name()).isEqualTo("Rev");
        assertThat(page.items().get(0).workflow().owner().email()).isEqualTo("own@x.test");

        when(queries.page(null, null, 10, 0L)).thenReturn(List.of());
        when(queries.count(null, null)).thenReturn(0L);
        assertThat(service.list(null, null, 0, 10).items()).isEmpty();
    }

    @Test
    void reportDetailAndHistoryWorkAndThrowOnUnknownIds() {
        when(queries.find(reportId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.reportDetail(reportId)).isInstanceOf(NotFoundException.class);

        UUID reporter = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        ReportRow row = sampleRow(reportId, workflowId, reporter, owner, null);
        when(queries.find(reportId)).thenReturn(Optional.of(row));
        when(userDirectory.findStoredNamesByIds(any())).thenReturn(Map.of(staffId, "Mod", reporter, "Rep", owner, "Own"));
        when(userDirectory.findEmailsByIds(any())).thenReturn(Map.of(reporter, "r@t", owner, "o@t"));

        WorkflowModerationAction action = new WorkflowModerationAction(UUID.randomUUID(), workflowId, reportId,
                "report", "hide", staffId, "spam", "note", WorkflowModerationStatus.HIDDEN, NOW);
        when(history.findByWorkflowIdOrderByCreatedAtDescIdDesc(workflowId)).thenReturn(List.of(action));

        ReportDetailView detail = service.reportDetail(reportId);
        assertThat(detail.internalNote()).isEqualTo("internal note");
        assertThat(detail.history()).singleElement().satisfies(h -> {
            assertThat(h.moderatorName()).isEqualTo("Mod");
            assertThat(h.moderationStatus()).isEqualTo("hidden");
        });

        when(workflows.existsById(workflowId)).thenReturn(false);
        assertThatThrownBy(() -> service.history(workflowId)).isInstanceOf(NotFoundException.class);

        when(workflows.existsById(workflowId)).thenReturn(true);
        when(history.findByWorkflowIdOrderByCreatedAtDescIdDesc(workflowId)).thenReturn(List.of());
        List<HistoryEntry> emptyHistory = service.history(workflowId);
        assertThat(emptyHistory).isEmpty();
    }
}
