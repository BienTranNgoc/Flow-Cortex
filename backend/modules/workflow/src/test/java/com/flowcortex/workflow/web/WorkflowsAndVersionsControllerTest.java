package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.DiffSide;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.VersionDiffView;
import com.flowcortex.workflow.api.VersionPinView;
import com.flowcortex.workflow.api.VersionSavedView;
import com.flowcortex.workflow.api.VersionSnapshotView;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.api.WorkflowService;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.api.WorkflowVersionDetailView;
import com.flowcortex.workflow.api.WorkflowVersionPageView;
import com.flowcortex.workflow.api.WorkflowVersionService;
import com.flowcortex.workflow.api.WorkflowVersionView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.application.WorkflowForkService;
import com.flowcortex.workflow.application.WorkflowSharingService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class WorkflowsAndVersionsControllerTest {

    private final WorkflowService workflowService = mock(WorkflowService.class);
    private final WorkflowRunService runService = mock(WorkflowRunService.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final WorkflowCostEstimator costs = mock(WorkflowCostEstimator.class);
    private final RunStepCredits stepCredits = mock(RunStepCredits.class);
    private final WorkflowSharingService sharingService = mock(WorkflowSharingService.class);
    private final WorkflowForkService forkService = mock(WorkflowForkService.class);
    private final WorkflowVersionService versionService = mock(WorkflowVersionService.class);

    private final WorkflowsController workflowsController = new WorkflowsController(
            workflowService, runService, users, credits, costs, sharingService, forkService, stepCredits);
    private final WorkflowVersionsController versionsController = new WorkflowVersionsController(
            versionService, users, costs);

    private final UUID ownerId = UUID.randomUUID();
    private final UUID wfId = UUID.randomUUID();
    private final UUID stepId = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(ownerId.toString()).build();
    private final Instant now = Instant.parse("2026-12-01T10:00:00Z");

    @BeforeEach
    void setUp() {
        when(users.require(jwt)).thenReturn(ownerId);
    }

    private WorkflowStepView sampleStep(String config) {
        return new WorkflowStepView(stepId, 1, "Step 1", "llm", "inline", "in", config);
    }

    private WorkflowView sampleWorkflow() {
        return new WorkflowView(wfId, ownerId, "Demo", WorkflowVisibility.PUBLIC, now, now,
                List.of(sampleStep("{\"k\":\"v\"}"), sampleStep(null)), true, "published", null, null);
    }

    @Test
    void workflowsControllerCoversAllRoutesAndStepParsing() {
        WorkflowView wf = sampleWorkflow();
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setRemoteAddr("127.0.0.1");

        when(workflowService.listVisibleWorkflows(ownerId)).thenReturn(List.of(wf));
        assertThat(workflowsController.listWorkflows(jwt).getBody()).hasSize(1);

        when(workflowService.getVisibleWorkflow(ownerId, wfId)).thenReturn(wf);
        assertThat(workflowsController.getWorkflow(jwt, wfId, null, http).getBody().id()).isEqualTo(wfId);
        verify(sharingService, never()).admitByKey(any(), any(), any(), any());

        workflowsController.getWorkflow(jwt, wfId, "share-key", http);
        verify(sharingService).admitByKey(eq(ownerId), eq(wfId), eq("share-key"), any());

        when(workflowService.createDraft(ownerId, "My WF")).thenReturn(wf);
        assertThat(workflowsController.createWorkflow(jwt, new CreateWorkflowRequest(" My WF ")).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(workflowService.updateWorkflow(eq(ownerId), eq(wfId), any())).thenReturn(wf);
        assertThat(workflowsController.updateWorkflow(jwt, wfId,
                new UpdateWorkflowRequest("Renamed", "published", true, false)).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        assertThat(workflowsController.deleteWorkflow(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(workflowService).deleteWorkflow(ownerId, wfId);

        when(workflowService.addStep(eq(ownerId), eq(wfId), any())).thenReturn(sampleStep("{\"a\":1}"));
        assertThat(workflowsController.addStep(jwt, wfId,
                new CreateStepRequest("s", "llm", null, null, 1)).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        when(workflowService.updateStep(eq(ownerId), eq(wfId), eq(stepId), any())).thenReturn(sampleStep(null));
        assertThat(workflowsController.updateStep(jwt, wfId, stepId,
                new UpdateStepRequest("s2", null, null, null)).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(workflowsController.deleteStep(jwt, wfId, stepId).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        verify(workflowService).deleteStep(ownerId, wfId, stepId);

        when(workflowService.reorderSteps(ownerId, wfId, List.of(stepId))).thenReturn(wf);
        assertThat(workflowsController.reorderSteps(jwt, wfId, new ReorderStepsRequest(List.of(stepId)))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        when(forkService.fork(ownerId, wfId)).thenReturn(wf);
        assertThat(workflowsController.forkWorkflow(jwt, wfId).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        RunView run = new RunView(UUID.randomUUID(), wfId, ownerId, "running", "in", null, now, null, List.of());
        when(runService.startRun(eq(ownerId), eq(wfId), eq("in"), eq(null), eq(null), eq(null),
                eq(null), eq(false))).thenReturn(run);
        assertThat(workflowsController.startRun(jwt, wfId, null, http,
                new StartRunRequest("in", null, null, null, null, null)).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(runService.startRun(eq(ownerId), eq(wfId), eq("in"), eq(null), eq(null), eq(null),
                eq(new RunOptions("nova", null)), eq(true))).thenReturn(run);
        assertThat(workflowsController.startRun(jwt, wfId, "k2", http,
                new StartRunRequest("in", null, null, null, new RunOptionsRequest("nova", null), true))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        WorkflowStepView broken = new WorkflowStepView(stepId, 1, "Bad", "llm", "inline", null, "{bad-json");
        assertThatThrownBy(() -> WorkflowStepResponse.from(broken)).isInstanceOf(IllegalStateException.class);

        WorkflowArtifactDocument doc = new WorkflowArtifactDocument(1, now,
                new WorkflowArtifactDocument.Workflow("Demo"),
                List.of(new WorkflowArtifactDocument.Step(1, "s", "llm", null, Map.of("k", "v"))),
                List.of(new WorkflowArtifactDocument.DataEntry("k", "json", Map.of())), null);
        assertThat(doc.formatVersion()).isEqualTo(1);
    }

    @Test
    void workflowVersionsControllerCoversAllRoutesAndBranches() {
        UUID versionId = UUID.randomUUID();
        WorkflowVersionView vView = new WorkflowVersionView(versionId, 1, "init", "manual", null,
                ownerId, now, now, true);

        when(versionService.list(ownerId, wfId, null, 50))
                .thenReturn(new WorkflowVersionPageView(List.of(vView), null));
        assertThat(versionsController.listWorkflowVersions(jwt, wfId, null, 50).getBody().items()).hasSize(1);

        VersionSnapshotView.Step snapStep = new VersionSnapshotView.Step(stepId, 1, "s", "llm", null, "in");
        WorkflowVersionDetailView detail = new WorkflowVersionDetailView(vView,
                new VersionSnapshotView("Demo", false, List.of(snapStep)));
        when(versionService.get(ownerId, wfId, 1)).thenReturn(detail);
        assertThat(versionsController.getWorkflowVersion(jwt, wfId, 1).getBody().snapshot().steps()).hasSize(1);

        when(versionService.save(ownerId, wfId, null)).thenReturn(new VersionSavedView(vView, true));
        assertThat(versionsController.saveWorkflowVersion(jwt, wfId, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        when(versionService.save(ownerId, wfId, "v2")).thenReturn(new VersionSavedView(vView, false));
        assertThat(versionsController.saveWorkflowVersion(jwt, wfId, new SaveVersionRequest("v2")).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(versionService.rename(ownerId, wfId, 1, "renamed")).thenReturn(vView);
        assertThat(versionsController.renameWorkflowVersion(jwt, wfId, 1, new RenameVersionRequest("renamed"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        when(versionService.rollback(ownerId, wfId, 1, null)).thenReturn(new VersionSavedView(vView, false));
        assertThat(versionsController.rollbackWorkflowVersion(jwt, wfId, 1, null).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(versionService.rollback(ownerId, wfId, 1, "rb")).thenReturn(new VersionSavedView(vView, true));
        assertThat(versionsController.rollbackWorkflowVersion(jwt, wfId, 1, new SaveVersionRequest("rb"))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        when(versionService.hotfix(ownerId, wfId, null)).thenReturn(new VersionSavedView(vView, false));
        assertThat(versionsController.hotfixWorkflow(jwt, wfId, null).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        when(versionService.hotfix(ownerId, wfId, "fix")).thenReturn(new VersionSavedView(vView, true));
        assertThat(versionsController.hotfixWorkflow(jwt, wfId, new HotfixRequest("fix")).getStatusCode())
                .isEqualTo(HttpStatus.OK);

        VersionDiffView diff = new VersionDiffView(new DiffSide("v1", 1), new DiffSide("draft", null), false,
                new VersionDiffView.NameChange(true, "old", "new"),
                List.of(new VersionDiffView.StepChange(stepId.toString(), "modified", 1, 1, "s", "llm",
                        List.of("name"), Map.of(), Map.of())));
        when(versionService.diff(ownerId, wfId, "1", "draft")).thenReturn(diff);
        ResponseEntity<WorkflowVersionDiffResponse> diffResp =
                versionsController.diffWorkflowVersions(jwt, wfId, "1", "draft");
        assertThat(diffResp.getBody().steps()).hasSize(1);

        WorkflowView wf = sampleWorkflow();
        when(versionService.setPublishedVersion(ownerId, wfId, null)).thenReturn(wf);
        assertThat(versionsController.setPublishedWorkflowVersion(jwt, wfId, null).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        when(versionService.setPublishedVersion(ownerId, wfId, versionId)).thenReturn(wf);
        assertThat(versionsController.setPublishedWorkflowVersion(jwt, wfId, new PublishedVersionRequest(versionId))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        VersionPinView pin = new VersionPinView(1, "stable", now);
        when(versionService.getPin(ownerId, wfId)).thenReturn(pin);
        assertThat(versionsController.getWorkflowVersionPin(jwt, wfId).getBody().pinnedVersion()).isEqualTo(1);

        when(versionService.pin(ownerId, wfId, 1, "stable")).thenReturn(pin);
        assertThat(versionsController.pinWorkflowVersion(jwt, wfId, new PinVersionRequest(1, "stable"))
                .getBody().reason()).isEqualTo("stable");

        assertThat(versionsController.unpinWorkflowVersion(jwt, wfId).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        verify(versionService).unpin(ownerId, wfId);
    }
}
