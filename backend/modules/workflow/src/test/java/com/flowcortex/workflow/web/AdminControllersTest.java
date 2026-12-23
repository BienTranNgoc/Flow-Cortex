package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.workflow.api.AdminRunDetailView;
import com.flowcortex.workflow.api.AdminRunFilter;
import com.flowcortex.workflow.api.AdminRunStepView;
import com.flowcortex.workflow.api.AdminRunView;
import com.flowcortex.workflow.api.AdminWorkflowFilter;
import com.flowcortex.workflow.api.AdminWorkflowRow;
import com.flowcortex.workflow.api.DayCount;
import com.flowcortex.workflow.api.MediaJobView;
import com.flowcortex.workflow.api.ShareSettingsView;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowReportView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.application.Caller;
import com.flowcortex.workflow.application.ModerationRules.Action;
import com.flowcortex.workflow.application.ModerationViews;
import com.flowcortex.workflow.application.RunCancellation;
import com.flowcortex.workflow.application.ShareExpiry;
import com.flowcortex.workflow.application.WorkflowAuthoring;
import com.flowcortex.workflow.application.WorkflowModerationService;
import com.flowcortex.workflow.application.WorkflowSharingService;
import com.flowcortex.workflow.application.WorkflowTransferService;
import com.flowcortex.workflow.application.WorkflowUsage;
import com.flowcortex.workflow.web.ModerationRequests.ModerationRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.servlet.LocaleResolver;

class AdminControllersTest {

    private final UUID adminId = UUID.randomUUID();
    private final UUID wfId = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-01T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(adminId.toString()).build();

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final WorkflowCostEstimator costs = mock(WorkflowCostEstimator.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final LocaleResolver localeResolver = mock(LocaleResolver.class);

    @BeforeEach
    void setUp() {
        when(users.require(jwt)).thenReturn(adminId);
        when(localeResolver.resolveLocale(any())).thenReturn(Locale.ENGLISH);
        when(messages.getMessage(eq("problem.validationFailed"), eq(null), eq(Locale.ENGLISH)))
                .thenReturn("Validation failed");
        when(messages.getMessage(eq("admin.runs.rangeInvalid"), eq(null), eq(Locale.ENGLISH)))
                .thenReturn("Invalid range");
        when(messages.getMessage(any(LocalizedMessage.class), eq(Locale.ENGLISH))).thenReturn("Localized issue");
    }

    private WorkflowView sampleWorkflow() {
        return new WorkflowView(wfId, adminId, "Demo", WorkflowVisibility.PRIVATE, now, now, List.of(),
                true, "published", null, null);
    }

    @Test
    void adminRunsControllerCoversAllEndpointsAndRangeCheck() {
        WorkflowRunService runService = mock(WorkflowRunService.class);
        RunCancellation cancellation = mock(RunCancellation.class);
        AdminRunsController controller = new AdminRunsController(runService, cancellation, mock(WorkflowUsage.class), clock, messages,
                localeResolver);

        AdminRunView finishedRun = new AdminRunView(runId, wfId, "WF", adminId, "a@b.com", "completed",
                null, now, now.plusSeconds(30), 5L);
        AdminRunView runningRun = new AdminRunView(UUID.randomUUID(), wfId, "WF", adminId, null, "running",
                null, now, null, null);
        when(runService.listAllRuns(any(AdminRunFilter.class), eq(0), eq(20)))
                .thenReturn(new PageView<>(List.of(finishedRun), 0, 20, 1));
        assertThat(controller.listRuns(0, 20, "completed", wfId, now, now.plusSeconds(10)).getBody().items())
                .hasSize(1);
        assertThat(controller.listRuns(0, 20, null, null, null, now).getBody().items()).hasSize(1);
        assertThat(controller.listRuns(0, 20, null, null, now, null).getBody().items()).hasSize(1);

        assertThatThrownBy(() -> controller.listRuns(0, 20, null, null, now, now))
                .isInstanceOf(RuntimeException.class);
        ProblemDetail rangeProblem = controller.rangeInvalid(new MockHttpServletRequest());
        assertThat(rangeProblem.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST.value());

        AdminRunStepView stepView = new AdminRunStepView(1, "llm", "inline", "completed", 1, 1, 100,
                null, null, now, now, now);
        AdminRunDetailView detail = new AdminRunDetailView(runId, wfId, "WF", adminId, "a@b.com", "completed",
                null, now, now, 5L, List.of(stepView));
        when(runService.getAdminRun(runId)).thenReturn(detail);
        assertThat(controller.getRun(runId).getBody().steps()).hasSize(1);

        when(runService.listAllRuns(any(AdminRunFilter.class), eq(0), eq(1000)))
                .thenReturn(new PageView<>(List.of(finishedRun, runningRun), 0, 1000, 2));
        ResponseEntity<String> exported = controller.exportRuns("completed", wfId, null, null);
        assertThat(exported.getHeaders().getFirst("X-Total-Count")).isEqualTo("2");
        assertThat(exported.getBody()).contains("Run ID").contains(runId.toString());

        assertThat(controller.cancelRun(jwt, runId).getBody().id()).isEqualTo(runId);
        verify(cancellation).cancelRunAsAdmin(adminId, runId);

        MediaJobView job = new MediaJobView(stepId, runId, 1, "video", "running", 1, 0, now, now, now, now,
                40, null, null, now, null);
        when(runService.listRemoteSteps(0, 20, "running")).thenReturn(new PageView<>(List.of(job), 0, 20, 1));
        assertThat(controller.listMediaJobs(0, 20, "running").getBody().items()).hasSize(1);
    }

    @Test
    void adminWorkflowsControllerCoversAllRoutes() {
        WorkflowAuthoring authoring = mock(WorkflowAuthoring.class);
        WorkflowSharingService sharing = mock(WorkflowSharingService.class);
        AdminWorkflowsController controller = new AdminWorkflowsController(authoring, users, costs, sharing);
        WorkflowView wf = sampleWorkflow();
        WorkflowStepView step = new WorkflowStepView(stepId, 1, "S1", "llm", "inline", null, null);
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setRemoteAddr("127.0.0.1");

        when(sharing.setVisibility(eq(Caller.admin(adminId)), eq(wfId), eq(WorkflowVisibility.PUBLIC), eq(ShareExpiry.KEEP),
                any()))
                .thenReturn(new ShareSettingsView(WorkflowVisibility.PUBLIC, null, null, null));
        assertThat(controller.setVisibility(jwt, wfId, new SetVisibilityRequest("public", null), http)
                .getBody().visibility()).isEqualTo(WorkflowVisibility.PUBLIC);

        when(authoring.createDraft(adminId, "New")).thenReturn(wf);
        assertThat(controller.createWorkflow(jwt, new CreateWorkflowRequest(" New ")).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(authoring.updateWorkflow(eq(Caller.admin(adminId)), eq(wfId), any())).thenReturn(wf);
        assertThat(controller.updateWorkflow(jwt, wfId, new UpdateWorkflowRequest("R", "draft", false, false))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(controller.deleteWorkflow(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(authoring).deleteWorkflow(Caller.admin(adminId), wfId);

        when(authoring.addStep(eq(Caller.admin(adminId)), eq(wfId), any())).thenReturn(step);
        assertThat(controller.addStep(jwt, wfId, new CreateStepRequest("s", "llm", null, null, 1))
                .getStatusCode()).isEqualTo(HttpStatus.CREATED);

        when(authoring.updateStep(eq(Caller.admin(adminId)), eq(wfId), eq(stepId), any())).thenReturn(step);
        assertThat(controller.updateStep(jwt, wfId, stepId, new UpdateStepRequest("s", null, null, null))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(controller.deleteStep(jwt, wfId, stepId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(authoring).deleteStep(Caller.admin(adminId), wfId, stepId);

        when(authoring.reorderSteps(Caller.admin(adminId), wfId, List.of(stepId))).thenReturn(wf);
        assertThat(controller.reorderSteps(jwt, wfId, new ReorderStepsRequest(List.of(stepId))).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void adminWorkflowReportsAndTransferControllersCoverAllRoutes() throws Exception {
        WorkflowUsage usage = mock(WorkflowUsage.class);
        AdminWorkflowReportsController reportsController = new AdminWorkflowReportsController(usage, clock);

        AdminWorkflowRow row = new AdminWorkflowRow(wfId, "Demo", adminId, "a@b.com", "published", true, 2,
                10, 4, now, now, now);
        when(usage.listWorkflows(any(AdminWorkflowFilter.class), eq(0), eq(20)))
                .thenReturn(new PageView<>(List.of(row), 0, 20, 1));
        assertThat(reportsController.listWorkflows(0, 20, "published", "  demo  ", null).getBody().items()).hasSize(1);
        assertThat(reportsController.listWorkflows(0, 20, null, "   ", null).getBody().items()).hasSize(1);
        assertThat(reportsController.listWorkflows(0, 20, null, null, null).getBody().items()).hasSize(1);

        when(usage.exportWorkflows(any(AdminWorkflowFilter.class)))
                .thenReturn(new PageView<>(List.of(row), 0, 1000, 1));
        ResponseEntity<String> csv = reportsController.exportWorkflows("published", null);
        assertThat(csv.getHeaders().getFirst(AdminWorkflowReportsController.TOTAL_COUNT_HEADER)).isEqualTo("1");
        assertThat(csv.getBody()).contains("Demo");

        WorkflowReportView reportView = new WorkflowReportView(row, Map.of("completed", 10L), now,
                List.of(new DayCount(LocalDate.of(2026, 12, 1), 4, 1)));
        when(usage.report(wfId)).thenReturn(reportView);
        assertThat(reportsController.getReport(wfId).getBody().series()).hasSize(1);

        WorkflowTransferService transfer = mock(WorkflowTransferService.class);
        AdminWorkflowTransferController transferController = new AdminWorkflowTransferController(
                transfer, users, costs, messages, localeResolver);

        ObjectNode artifact = new ObjectMapper().createObjectNode().put("formatVersion", 1);
        when(transfer.export(adminId, wfId)).thenReturn(new WorkflowTransferService.Exported(artifact, "demo.json"));
        ResponseEntity<String> exp = transferController.exportWorkflow(jwt, wfId);
        assertThat(exp.getBody()).contains("formatVersion");

        UUID token = UUID.randomUUID();
        WorkflowTransferService.ReviewView reviewView = new WorkflowTransferService.ReviewView(
                token, now, "Demo", 1, false, true,
                List.of(new WorkflowTransferService.IssueView("C1", "advisory", 1, "url", new LocalizedMessage("i"))),
                List.of(new WorkflowTransferService.TargetView(1, "http", "url", "https://example.com")),
                List.of("promo"));
        when(transfer.review(eq(adminId), any(byte[].class))).thenReturn(reviewView);
        MockHttpServletRequest reviewHttp = new MockHttpServletRequest();
        reviewHttp.setContent("{}".getBytes(StandardCharsets.UTF_8));
        ResponseEntity<ImportReviewResponse> revResp = transferController.reviewImport(jwt, reviewHttp);
        assertThat(revResp.getBody().issues()).hasSize(1);
        assertThat(revResp.getBody().outboundTargets()).hasSize(1);
        assertThat(revResp.getBody().dataStoreKeys()).containsExactly("promo");

        HttpServletRequest failingReq = mock(HttpServletRequest.class);
        when(failingReq.getInputStream()).thenThrow(new IOException("boom"));
        assertThatThrownBy(() -> transferController.reviewImport(jwt, failingReq))
                .isInstanceOf(UncheckedIOException.class);

        when(transfer.importReviewed(adminId, "tok", true))
                .thenReturn(new WorkflowTransferService.ImportResult(sampleWorkflow(), true));
        assertThat(transferController.importWorkflow(jwt, new ImportWorkflowRequest("tok", true)).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(transfer.importReviewed(adminId, "tok", false))
                .thenReturn(new WorkflowTransferService.ImportResult(sampleWorkflow(), false));
        assertThat(transferController.importWorkflow(jwt, new ImportWorkflowRequest("tok", false)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void adminModerationControllersCoverAllActionsAndResponses() {
        WorkflowModerationService moderation = mock(WorkflowModerationService.class);
        AdminWorkflowModerationController modController = new AdminWorkflowModerationController(moderation, users);
        AdminWorkflowReportQueueController queueController = new AdminWorkflowReportQueueController(moderation, users);

        ModerationViews.Person person = new ModerationViews.Person(adminId, "Staff", "s@b.com");
        ModerationViews.WorkflowRef wfRef = new ModerationViews.WorkflowRef(wfId, "Demo", "published", "public",
                "hidden", false, person);
        ModerationViews.ReportView reportWithReviewer = new ModerationViews.ReportView(
                UUID.randomUUID(), "spam", "details", "hidden", "hide", now, now, person, person, wfRef);
        ModerationViews.ReportView reportPending = new ModerationViews.ReportView(
                UUID.randomUUID(), "spam", null, "pending", null, null, now, person, null, wfRef);
        ModerationViews.HistoryEntry entry = new ModerationViews.HistoryEntry(
                UUID.randomUUID(), "hide", "report", reportWithReviewer.id(), adminId, "Staff",
                "spam", "note", "hidden", now);
        ModerationViews.ReportDetailView detail = new ModerationViews.ReportDetailView(
                reportWithReviewer, "note", List.of(entry));
        ModerationViews.ModerationOutcome outcome = new ModerationViews.ModerationOutcome(wfId, "hidden");

        when(moderation.actDirect(eq(adminId), eq(wfId), any(Action.class), any(), any())).thenReturn(outcome);
        assertThat(modController.hide(jwt, wfId, new ModerationRequest("r", "n")).getBody().moderationStatus())
                .isEqualTo("hidden");
        assertThat(modController.remove(jwt, wfId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modController.restore(jwt, wfId, new ModerationRequest("ok", null)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        when(moderation.history(wfId)).thenReturn(List.of(entry));
        assertThat(modController.history(wfId).getBody()).hasSize(1);

        when(moderation.list("pending", "spam", 0, 20))
                .thenReturn(new PageView<>(List.of(reportWithReviewer, reportPending), 0, 20, 2));
        assertThat(queueController.list(0, 20, "pending", "spam").getBody().items()).hasSize(2);

        UUID reportId = reportWithReviewer.id();
        when(moderation.reportDetail(reportId)).thenReturn(detail);
        assertThat(queueController.get(reportId).getBody().history()).hasSize(1);
        assertThat(queueController.dismiss(jwt, reportId, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(queueController.resolve(jwt, reportId, new ModerationRequest("ok", "n")).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(queueController.hide(jwt, reportId, new ModerationRequest("r", null)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(queueController.remove(jwt, reportId, new ModerationRequest("r", null)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(queueController.restore(jwt, reportId, new ModerationRequest("r", null)).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }
}
