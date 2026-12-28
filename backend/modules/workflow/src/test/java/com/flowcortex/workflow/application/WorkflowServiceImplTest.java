package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.StepEdit;
import com.flowcortex.workflow.api.UpdateWorkflow;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.api.WorkflowVisibility;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStatus;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.domain.WorkflowVersion;
import com.flowcortex.workflow.domain.WorkflowVersionSource;
import com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowVersionRepository;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** {@link WorkflowServiceImpl}. */
class WorkflowServiceImplTest {

    private final WorkflowTrash trash = mock(WorkflowTrash.class);
    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowStepRepository workflowStepRepository = mock(WorkflowStepRepository.class);
    private final MediaJobs mediaJobs = mock(MediaJobs.class);
    private final StepExecutorRegistry registry =
            new StepExecutorRegistry(mediaJobs, Clock.systemUTC());
    private final WorkflowVersionRepository versionRepository = mock(WorkflowVersionRepository.class);
    private final WorkflowWriteAccess writeAccess = new WorkflowWriteAccess(workflowRepository, registry,
            Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
            CatalogFixtures.messages());
    private final WorkflowBookmarkRepository bookmarkRepository = mock(WorkflowBookmarkRepository.class);
    private final com.flowcortex.workflow.api.WorkflowCostEstimator costs =
            mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class);
    private final WorkflowServiceImpl service = new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository,
            registry, writeAccess,
            new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
            new ServedDefinitions(workflowStepRepository, versionRepository),
            costs, bookmarkRepository);

    {
        when(versionRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void getVisibleWorkflowNotVisibleIsNotFound() {
        UUID ownerId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        when(workflowRepository.findVisibleTo(workflowId, ownerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getVisibleWorkflow(ownerId, workflowId))
                .isInstanceOf(NotFoundException.class);
    }

    private static final UUID ANA = UUID.randomUUID();
    private static final UUID BEN = UUID.randomUUID();
    private static final UUID CLEO = UUID.randomUUID();
    private static final UUID NIL_OWNER = new UUID(0L, 0L);
    private static final int CONFIG_CAP = 50_000;

    private Workflow stored(Workflow workflow) {
        when(workflowRepository.findByIdAndDeletedAtIsNull(workflow.getId())).thenReturn(Optional.of(workflow));
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return workflow;
    }

    private List<WorkflowStep> withSteps(Workflow workflow, String... types) {
        List<WorkflowStep> steps = new java.util.ArrayList<>();
        for (int i = 0; i < types.length; i++) {
            steps.add(new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) (i + 1), "s" + (i + 1), types[i],
                    null));
        }
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(workflowStepRepository.findMaxStepOrder(workflow.getId())).thenReturn(types.length);
        for (WorkflowStep step : steps) {
            when(workflowStepRepository.findById(step.getId())).thenReturn(Optional.of(step));
        }
        return steps;
    }

    private static Workflow published(UUID owner, boolean shared) {
        return new Workflow(UUID.randomUUID(), owner, "W", shared);
    }

    private static Workflow draft(UUID owner, boolean shared) {
        Workflow workflow = Workflow.draft(UUID.randomUUID(), owner, "W");
        if (shared) {
            workflow.makeListedOrPrivate(WorkflowVisibility.PUBLIC);
        }
        return workflow;
    }

    /** Makes the visibility query answer for {@code caller}, as it does for a published public workflow. */
    private void visibleTo(UUID caller, Workflow workflow) {
        when(workflowRepository.findVisibleTo(workflow.getId(), caller)).thenReturn(Optional.of(workflow));
    }

    private static org.assertj.core.api.ThrowableAssert.ThrowingCallable[] memberWrites(WorkflowServiceImpl service,
            UUID callerId, Workflow workflow) {
        UUID stepId = UUID.randomUUID();
        return new org.assertj.core.api.ThrowableAssert.ThrowingCallable[] {
            () -> service.updateWorkflow(callerId, workflow.getId(), new UpdateWorkflow("x", null)),
            () -> service.deleteWorkflow(callerId, workflow.getId()),
            () -> service.addStep(callerId, workflow.getId(), new NewStep(null, "echo", null, null)),
            () -> service.updateStep(callerId, workflow.getId(), stepId, new StepEdit("x", null, null))
        };
    }

    private static void assertStatus(Throwable e, HttpStatus status) {
        assertThat(e).isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(status));
    }

    @Test
    void aNonOwnerWhoCanSeeTheWorkflowGetsForbidden() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow, "echo");
        visibleTo(BEN, workflow);

        for (var write : memberWrites(service, BEN, workflow)) {
            assertThatThrownBy(write).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        }

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void aGrantHolderOfAnUnlistedWorkflowGetsForbiddenOnEveryWriteNotNotFound() {
        Workflow workflow = published(ANA, false);
        workflow.makeUnlisted("K", java.time.Instant.now(), null);
        stored(workflow);
        withSteps(workflow, "echo");
        visibleTo(BEN, workflow);
        when(workflowRepository.findActiveById(workflow.getId())).thenReturn(Optional.of(workflow));

        for (var write : memberWrites(service, BEN, workflow)) {
            assertThatThrownBy(write).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        }
        assertThatThrownBy(() -> writeAccess.loadForOwnerRead(Caller.member(BEN), workflow.getId()))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> writeAccess.loadForOwnerRead(Caller.member(CLEO), workflow.getId()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void anOwnerOrAdminReadsTheOwnerViewWithoutTheRowLock() {
        Workflow workflow = published(ANA, false);
        when(workflowRepository.findActiveById(workflow.getId())).thenReturn(Optional.of(workflow));

        assertThat(writeAccess.loadForOwnerRead(Caller.member(ANA), workflow.getId())).isSameAs(workflow);
        assertThat(writeAccess.loadForOwnerRead(Caller.admin(CLEO), workflow.getId())).isSameAs(workflow);
        verify(workflowRepository, never()).findByIdAndDeletedAtIsNull(any());
    }

    @Test
    void updateSetsAllowFork() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow, "echo");

        WorkflowView on = service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, null, true));
        assertThat(workflow.isAllowFork()).isTrue();
        assertThat(on.allowFork()).isTrue();

        WorkflowView untouched = service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow("W2", null, null));
        assertThat(workflow.isAllowFork()).isTrue();
        assertThat(untouched.allowFork()).isTrue();

        service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, null, false));
        assertThat(workflow.isAllowFork()).isFalse();
    }

    @Test
    void aNonOwnerCannotSetAllowFork() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow, "echo");
        visibleTo(BEN, workflow);

        assertThatThrownBy(() -> service.updateWorkflow(BEN, workflow.getId(),
                new UpdateWorkflow(null, null, true))).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));

        assertThat(workflow.isAllowFork()).isFalse();
        verify(workflowRepository, never()).save(any());
    }

    @Test
    void anAdminSetsAllowForkOnAnyWorkflow() {
        Workflow seeded = stored(published(NIL_OWNER, true));
        withSteps(seeded, "echo");
        Workflow members = stored(published(ANA, false));
        withSteps(members, "echo");

        service.updateWorkflow(Caller.admin(CLEO), seeded.getId(), new UpdateWorkflow(null, null, true));
        service.updateWorkflow(Caller.admin(CLEO), members.getId(), new UpdateWorkflow(null, null, true));

        assertThat(seeded.isAllowFork()).isTrue();
        assertThat(members.isAllowFork()).isTrue();
    }

    @Test
    void createdDraftsHaveForkingOff() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView view = service.createDraft(ANA, "Fresh");

        assertThat(view.allowFork()).isFalse();
        assertThat(view.forkCount()).isZero();
        assertThat(view.forkedFromId()).isNull();
    }

    @Test
    void aNonOwnerWhoCannotSeeTheDraftGetsNotFound() {
        Workflow sharedDraft = stored(draft(ANA, true));
        Workflow privatePublished = stored(published(ANA, false));

        for (Workflow workflow : List.of(sharedDraft, privatePublished)) {
            for (var write : memberWrites(service, BEN, workflow)) {
                assertThatThrownBy(write).isInstanceOf(NotFoundException.class);
            }
        }
    }

    @Test
    void theSeededNilOwnerWorkflowIsForbiddenToEveryMember() {
        Workflow seeded = stored(published(NIL_OWNER, true));

        for (UUID member : List.of(ANA, BEN)) {
            visibleTo(member, seeded);
            for (var write : memberWrites(service, member, seeded)) {
                assertThatThrownBy(write).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
            }
        }
    }

    @Test
    void publishingAPublishedWorkflowIsANoOp() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow);

        WorkflowView view = service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, "published"));

        assertThat(view.status()).isEqualTo("published");
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.PUBLISHED);
    }

    @Test
    void unpublishingMovesBackToDraft() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow);

        WorkflowView unpublished = service.updateWorkflow(ANA, workflow.getId(),
                new UpdateWorkflow(null, "draft"));
        WorkflowView republished = service.updateWorkflow(ANA, workflow.getId(),
                new UpdateWorkflow(null, "published"));

        assertThat(unpublished.status()).isEqualTo("draft");
        assertThat(republished.status()).isEqualTo("published");
    }

    @Test
    void publishingASharedDraftPinsItsFirstVersion() {
        Workflow workflow = stored(draft(ANA, true));
        withSteps(workflow, "echo", "echo");

        service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, "published"));

        ArgumentCaptor<WorkflowVersion> saved = ArgumentCaptor.forClass(WorkflowVersion.class);
        verify(versionRepository, atLeastOnce()).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(WorkflowVersion::getVersion).containsOnly(1);
        WorkflowVersion version = saved.getValue();
        assertThat(version.getVersion()).isEqualTo(1);
        assertThat(version.getSource()).isEqualTo(WorkflowVersionSource.PUBLISH);
        assertThat(version.getPublishedBy()).isEqualTo(ANA);
        assertThat(version.isReleased()).isTrue();
        assertThat(workflow.getPublishedVersionId()).isEqualTo(version.getId());
        assertThat(WorkflowSnapshots.parse(version.getSnapshot()).path("steps")).hasSize(2);
    }

    @Test
    void publishingAnUnsharedDraftSetsNoPointer() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "echo");

        service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, "published"));

        verify(versionRepository, never()).save(any());
        assertThat(workflow.getPublishedVersionId()).isNull();
    }

    @Test
    void republishingKeepsTheExistingPointer() {
        Workflow workflow = stored(published(ANA, true));
        withSteps(workflow, "echo");
        UUID pointed = UUID.randomUUID();
        workflow.pointTo(pointed);

        service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, "draft"));
        service.updateWorkflow(ANA, workflow.getId(), new UpdateWorkflow(null, "published"));

        assertThat(workflow.getPublishedVersionId()).isEqualTo(pointed);
        verify(versionRepository, never()).save(any());
    }

    @Test
    void anAdminEditToASystemWorkflowCreatesNoVersion() {
        Workflow seeded = stored(published(NIL_OWNER, true));
        withSteps(seeded, "echo");

        service.updateWorkflow(Caller.admin(CLEO), seeded.getId(), new UpdateWorkflow("Renamed", null));
        service.addStep(Caller.admin(CLEO), seeded.getId(), new NewStep(null, "echo", null, null));

        verify(versionRepository, never()).save(any());
        assertThat(seeded.getPublishedVersionId()).isNull();
    }

    private WorkflowVersion versionOf(Workflow workflow, int number, WorkflowStep... steps) {
        return new WorkflowVersion(UUID.randomUUID(), workflow.getId(), number, null, WorkflowVersionSource.PUBLISH,
                null, WorkflowSnapshots.of(workflow, List.of(steps)).toString(), workflow.getOwnerId(),
                Instant.now());
    }

    @Test
    void getVisibleWorkflowServesTheNonOwnerThePointedSteps() {
        Workflow workflow = published(ANA, true);
        withSteps(workflow, "echo", "echo");
        WorkflowVersion pointed = versionOf(workflow, 2,
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "old", "echo", null));
        workflow.pointTo(pointed.getId());
        when(versionRepository.findByIdIn(any())).thenReturn(List.of(pointed));
        when(workflowRepository.findVisibleTo(workflow.getId(), BEN)).thenReturn(Optional.of(workflow));
        when(workflowRepository.findVisibleTo(workflow.getId(), ANA)).thenReturn(Optional.of(workflow));

        WorkflowView seenByBen = service.getVisibleWorkflow(BEN, workflow.getId());
        WorkflowView seenByAna = service.getVisibleWorkflow(ANA, workflow.getId());

        assertThat(seenByBen.steps()).hasSize(1);
        assertThat(seenByBen.servedVersion()).isEqualTo(2);
        assertThat(seenByBen.publishedVersionId()).isEqualTo(pointed.getId());
        assertThat(seenByAna.steps()).hasSize(2);
        assertThat(seenByAna.servedVersion()).isNull();
    }

    @Test
    void aNonOwnersDetailCarriesNoConfigOrInputRef() {
        Workflow workflow = published(ANA, true);
        WorkflowStep step = new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "s", "echo",
                "{step:0.output}", "{\"prompt\":\"secret\"}");
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(List.of(step));
        when(workflowRepository.findVisibleTo(workflow.getId(), BEN)).thenReturn(Optional.of(workflow));
        when(workflowRepository.findVisibleTo(workflow.getId(), ANA)).thenReturn(Optional.of(workflow));

        WorkflowStepView seenByBen = service.getVisibleWorkflow(BEN, workflow.getId()).steps().getFirst();
        WorkflowStepView seenByAna = service.getVisibleWorkflow(ANA, workflow.getId()).steps().getFirst();

        assertThat(seenByBen.config()).isNull();
        assertThat(seenByBen.inputRef()).isNull();
        assertThat(seenByBen.type()).isEqualTo("echo");
        assertThat(seenByBen.mode()).isEqualTo("inline");
        assertThat(seenByAna.config()).isEqualTo("{\"prompt\":\"secret\"}");
        assertThat(seenByAna.inputRef()).isEqualTo("{step:0.output}");
    }

    @Test
    void aNonOwnersEstimateIsPricedFromTheServedConfigThatTheViewHides() {
        Workflow workflow = published(ANA, true);
        WorkflowStep step = new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "s", "echo", null,
                "{\"model\":\"pinned\"}");
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(List.of(step));
        when(workflowRepository.findVisibleTo(workflow.getId(), BEN)).thenReturn(Optional.of(workflow));
        when(costs.estimatedCredits(any())).thenAnswer(call -> {
            List<WorkflowStepView> priced = call.getArgument(0);
            return "{\"model\":\"pinned\"}".equals(priced.getFirst().config()) ? 42L : 1L;
        });

        WorkflowView seenByBen = service.getVisibleWorkflow(BEN, workflow.getId());

        assertThat(seenByBen.steps().getFirst().config()).isNull();
        assertThat(seenByBen.estimatedCredits(costs)).isEqualTo(42L);
    }

    @Test
    void aDeletedWorkflowIsNotFound() {
        UUID deletedId = UUID.randomUUID();
        when(workflowRepository.findByIdAndDeletedAtIsNull(deletedId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateWorkflow(ANA, deletedId, new UpdateWorkflow("x", null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deleteWorkflow(ANA, deletedId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.deleteWorkflow(Caller.admin(CLEO), deletedId))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void anAdminChangesAnotherOwnersDraftAndPublishedWorkflowButNotADeletedOne() {
        Caller admin = Caller.admin(CLEO);
        for (Workflow workflow : List.of(stored(draft(ANA, false)), stored(published(ANA, true)),
                stored(published(NIL_OWNER, true)))) {
            withSteps(workflow);

            WorkflowView renamed = service.updateWorkflow(admin, workflow.getId(),
                    new UpdateWorkflow("Fixed", null));
            assertThat(renamed.name()).isEqualTo("Fixed");
            assertThat(renamed.ownerId()).isEqualTo(workflow.getOwnerId());

            service.deleteWorkflow(admin, workflow.getId());
            assertThat(workflow.getDeletedAt()).isNotNull();
            verify(trash).deleted(workflow, CLEO);

            for (var write : memberWrites(service, BEN, workflow)) {
                assertThatThrownBy(write).isInstanceOf(RuntimeException.class);
            }
        }
        UUID deletedId = UUID.randomUUID();
        when(workflowRepository.findByIdAndDeletedAtIsNull(deletedId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateWorkflow(admin, deletedId, new UpdateWorkflow("x", null)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void theAdVideoWorkflowIsReadOnlyEvenForAnAdmin() {
        Caller admin = Caller.admin(CLEO);
        Workflow adVideo = stored(new Workflow(AdVideoWorkflow.ID, NIL_OWNER, "Ad Video", true));
        List<WorkflowStep> pvSteps = withSteps(adVideo, "echo");
        UUID pvStepId = pvSteps.get(0).getId();
        Workflow other = stored(published(NIL_OWNER, true));
        List<WorkflowStep> otherSteps = withSteps(other, "echo");

        assertThatThrownBy(() -> service.updateWorkflow(admin, adVideo.getId(),
                new UpdateWorkflow("x", "draft"))).isInstanceOf(ConflictException.class)
                .satisfies(e -> assertThat(((ConflictException) e).getDetail().code())
                        .isEqualTo("workflow.system.readOnly"));
        assertThatThrownBy(() -> service.deleteWorkflow(admin, adVideo.getId()))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.addStep(admin, adVideo.getId(), new NewStep(null, "echo", null, null)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.updateStep(admin, adVideo.getId(), pvStepId,
                new StepEdit("x", null, null))).isInstanceOf(ConflictException.class);
        assertThat(adVideo.getDeletedAt()).isNull();
        assertThat(adVideo.getName()).isEqualTo("Ad Video");
        verify(workflowStepRepository, never()).save(any());

        service.updateWorkflow(admin, other.getId(), new UpdateWorkflow("renamed", null));
        service.addStep(admin, other.getId(), new NewStep(null, "echo", null, null));
        service.updateStep(admin, other.getId(), otherSteps.get(0).getId(), new StepEdit("renamed", null, null));
        service.deleteWorkflow(admin, other.getId());
        assertThat(other.getDeletedAt()).isNotNull();
    }

    private static final String CONNECTOR_CONFIG =
            "{\"connector\":\"notion-main\",\"url\":\"https://api.notion.com/v1/users\"}";

    @SuppressWarnings("unchecked")
    private WorkflowServiceImpl serviceKnowingConnectorCalls() {
        org.springframework.beans.factory.ObjectProvider<StepExecutor> others =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        ConnectorCallStepExecutor connectorCall = new ConnectorCallStepExecutor(
                mock(com.flowcortex.connector.api.HttpConnector.class),
                mock(com.flowcortex.workflow.infrastructure.WorkflowRunRepository.class), DubFixtures.dub(), others);
        DriveReadStepExecutor driveRead = new DriveReadStepExecutor(mock(com.flowcortex.connector.api.GoogleDrive.class),
                mock(com.flowcortex.workflow.infrastructure.WorkflowRunRepository.class), DubFixtures.dub(), others,
                java.time.Clock.systemUTC());
        StepExecutorRegistry connectorRegistry =
                new StepExecutorRegistry(List.of(new EchoStepExecutor(), connectorCall, driveRead));
        return new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository, connectorRegistry,
                new WorkflowWriteAccess(workflowRepository, connectorRegistry,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                        CatalogFixtures.messages()),
                new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
                new ServedDefinitions(workflowStepRepository, versionRepository),
                mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class), bookmarkRepository);
    }

    private List<WorkflowStep> withEchoThenConnectorStep(Workflow workflow) {
        List<WorkflowStep> steps = List.of(
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "Say", "echo", null, null),
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 2, "Call", "connector.call", null,
                        CONNECTOR_CONFIG));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(workflowStepRepository.findMaxStepOrder(workflow.getId())).thenReturn(2);
        steps.forEach(step -> when(workflowStepRepository.findById(step.getId())).thenReturn(Optional.of(step)));
        return steps;
    }

    @Test
    void anAdminCannotAddOrEditAConnectorCallStepOnAnotherMembersWorkflow() {
        WorkflowServiceImpl connectorService = serviceKnowingConnectorCalls();
        Caller admin = Caller.admin(CLEO);
        Workflow workflow = stored(published(ANA, true));
        List<WorkflowStep> steps = withEchoThenConnectorStep(workflow);

        assertThatThrownBy(() -> connectorService.addStep(admin, workflow.getId(),
                new NewStep("Call", "connector.call", null, CONNECTOR_CONFIG)))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN))
                .satisfies(e -> assertThat(((ResponseStatusException) e).getDetailMessageCode())
                        .isEqualTo("workflow.notOwner"));
        assertThatThrownBy(() -> connectorService.updateStep(admin, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, "{\"connector\":\"notion-main\",\"method\":\"DELETE\","
                        + "\"url\":\"https://api.notion.com/v1/blocks/b1\"}", null)))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> connectorService.updateStep(admin, workflow.getId(), steps.get(1).getId(),
                new StepEdit("renamed", null, null))).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        verify(workflowStepRepository, never()).save(any());
        assertThat(steps.get(1).getConfig()).isEqualTo(CONNECTOR_CONFIG);
    }

    @Test
    void anAdminCannotAddOrEditADeliveryStepOnAnotherMembersWorkflow() {
        WorkflowServiceImpl connectorService = serviceKnowingConnectorCalls();
        Caller admin = Caller.admin(CLEO);
        Workflow workflow = stored(published(ANA, true));

        for (String type : List.of("telegram.deliver", "slack.deliver", "email.deliver")) {
            WorkflowStep send = new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "Send", type, null,
                    null);
            when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(List.of(send));
            when(workflowStepRepository.findById(send.getId())).thenReturn(Optional.of(send));

            assertThatThrownBy(() -> connectorService.addStep(admin, workflow.getId(),
                    new NewStep("Send", type, null, "{\"message\":\"Any text\"}")))
                    .as(type).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
            assertThatThrownBy(() -> connectorService.updateStep(admin, workflow.getId(), send.getId(),
                    new StepEdit(null, "{\"message\":\"Any text\"}", null)))
                    .as(type).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        }
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void anAdminStillEditsOtherStepsAndDeletesOrReordersAConnectorCallStepOfAnotherMember() {
        WorkflowServiceImpl connectorService = serviceKnowingConnectorCalls();
        Caller admin = Caller.admin(CLEO);
        Workflow workflow = stored(published(ANA, true));
        List<WorkflowStep> steps = withEchoThenConnectorStep(workflow);

        connectorService.addStep(admin, workflow.getId(), new NewStep("Say", "echo", null, null));
        connectorService.updateStep(admin, workflow.getId(), steps.get(0).getId(), new StepEdit("renamed", null, null));
        connectorService.reorderSteps(admin, workflow.getId(), List.of(steps.get(1).getId(), steps.get(0).getId()));
        connectorService.deleteStep(admin, workflow.getId(), steps.get(1).getId());

        verify(workflowStepRepository).deleteById(steps.get(1).getId());
    }

    @Test
    void theOwnerAddsAndEditsAConnectorCallStepWhetherOrNotAnAdmin() {
        WorkflowServiceImpl connectorService = serviceKnowingConnectorCalls();
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withEchoThenConnectorStep(workflow);

        for (Caller owner : List.of(Caller.member(ANA), Caller.admin(ANA))) {
            WorkflowStepView added = connectorService.addStep(owner, workflow.getId(),
                    new NewStep("Call", "connector.call", null, CONNECTOR_CONFIG));
            assertThat(added.type()).isEqualTo("connector.call");
            connectorService.updateStep(owner, workflow.getId(), steps.get(1).getId(), new StepEdit("renamed", null, null));
        }
        assertThat(steps.get(1).getName()).isEqualTo("renamed");
    }

    @Test
    void aMemberWhoIsNotTheOwnerKeepsTheirExistingRefusal() {
        WorkflowServiceImpl connectorService = serviceKnowingConnectorCalls();
        Workflow workflow = stored(published(ANA, true));
        withEchoThenConnectorStep(workflow);
        visibleTo(BEN, workflow);

        assertThatThrownBy(() -> connectorService.addStep(BEN, workflow.getId(),
                new NewStep("Call", "connector.call", null, CONNECTOR_CONFIG)))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
    }

    private static final String DRIVE_CONFIG = "{\"folderId\":\"1AbCdEfGhIjK\"}";

    private List<WorkflowStep> withEchoThenDriveReadStep(Workflow workflow) {
        List<WorkflowStep> steps = List.of(
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "Say", "echo", null, null),
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 2, "Read", "drive.read", null,
                        DRIVE_CONFIG));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(workflowStepRepository.findMaxStepOrder(workflow.getId())).thenReturn(2);
        steps.forEach(step -> when(workflowStepRepository.findById(step.getId())).thenReturn(Optional.of(step)));
        return steps;
    }

    @Test
    void anAdminCannotAddOrEditADriveReadStepOnAnotherMembersWorkflow() {
        WorkflowServiceImpl driveService = serviceKnowingConnectorCalls();
        Caller admin = Caller.admin(CLEO);
        Workflow workflow = stored(published(ANA, true));
        List<WorkflowStep> steps = withEchoThenDriveReadStep(workflow);

        assertThatThrownBy(() -> driveService.addStep(admin, workflow.getId(),
                new NewStep("Read", "drive.read", null, DRIVE_CONFIG)))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN))
                .satisfies(e -> assertThat(((ResponseStatusException) e).getDetailMessageCode())
                        .isEqualTo("workflow.notOwner"));
        assertThatThrownBy(() -> driveService.updateStep(admin, workflow.getId(), steps.get(1).getId(),
                new StepEdit("renamed", null, null))).satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> driveService.updateStep(admin, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, "{\"folderId\":\"9ZyXwVuTsRq\"}", null)))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        verify(workflowStepRepository, never()).save(any());
        assertThat(steps.get(1).getConfig()).isEqualTo(DRIVE_CONFIG);
        assertThat(steps.get(1).getName()).isEqualTo("Read");
    }

    @Test
    void anAdminStillDeletesAndReordersADriveReadStepOfAnotherMember() {
        WorkflowServiceImpl driveService = serviceKnowingConnectorCalls();
        Caller admin = Caller.admin(CLEO);
        Workflow workflow = stored(published(ANA, true));
        List<WorkflowStep> steps = withEchoThenDriveReadStep(workflow);

        driveService.reorderSteps(admin, workflow.getId(), List.of(steps.get(1).getId(), steps.get(0).getId()));
        driveService.deleteStep(admin, workflow.getId(), steps.get(1).getId());

        verify(workflowStepRepository).deleteById(steps.get(1).getId());
    }

    @Test
    void theOwnerAddsAndEditsADriveReadStepWhetherOrNotAnAdmin() {
        WorkflowServiceImpl driveService = serviceKnowingConnectorCalls();
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withEchoThenDriveReadStep(workflow);

        for (Caller owner : List.of(Caller.member(ANA), Caller.admin(ANA))) {
            WorkflowStepView added = driveService.addStep(owner, workflow.getId(),
                    new NewStep("Read", "drive.read", null, DRIVE_CONFIG));
            assertThat(added.type()).isEqualTo("drive.read");
            driveService.updateStep(owner, workflow.getId(), steps.get(1).getId(), new StepEdit("renamed", null, null));
        }
        assertThat(steps.get(1).getName()).isEqualTo("renamed");
    }

    @Test
    void appendingTakesTheNextStepOrder() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "echo", "echo");

        WorkflowStepView added = service.addStep(ANA, workflow.getId(), new NewStep("Say hi", "echo", null, null));

        assertThat(added.stepOrder()).isEqualTo(3);
        assertThat(added.type()).isEqualTo("echo");
        assertThat(added.name()).isEqualTo("Say hi");
    }

    @Test
    void appendingAFileReadingStepAfterAnInlineFirstStepIsRefusedNamingItsPosition() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "echo");

        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "extract_audio", null, null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].type"));
        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "teleport", null, null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].type"));

        verify(workflowStepRepository, never()).save(any());
    }

    private static NewStep renderReading(String outputName, boolean optional) {
        return new NewStep(null, "render_video", null, "{\"profile\":\"vertical_ad_v1\","
                + "\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\""
                + outputName + "\",\"inputKey\":\"audio\"" + (optional ? ",\"optional\":true" : "") + "}]}");
    }

    private void assertAppendRefused(Workflow workflow, NewStep step, String message) {
        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), step))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactly("steps[2].config " + message));
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void appendRefusesAnOutputInputNamingAFileTheSourceTypeDoesNotRecord() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "probe", "extract_audio");

        assertAppendRefused(workflow, renderReading("audio.wav", false),
                "outputInputs reads 'audio.wav' from step 2, which records only: source-audio.wav");
    }

    @Test
    void appendAcceptsADeclaredFile() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "probe", "extract_audio");

        WorkflowStepView added = service.addStep(ANA, workflow.getId(), renderReading("source-audio.wav", false));

        assertThat(added.stepOrder()).isEqualTo(3);
        assertThat(added.type()).isEqualTo("render_video");
    }

    @Test
    void anOptionalEntryNamingAFileOfATypeThatRecordsNoneIsRefused() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "probe", "generate_script");

        assertAppendRefused(workflow, renderReading("voice.wav", true),
                "outputInputs reads 'voice.wav' from step 2, which records no files");
    }

    @Test
    void anUndeclaredSourceTypeIsNotChecked() {
        Clock clock = Clock.systemUTC();
        StepExecutorRegistry withUndeclaredType = new StepExecutorRegistry(List.of(
                new RemoteStepExecutor("probe", mediaJobs, clock),
                new RemoteStepExecutor("mystery_capability", mediaJobs, clock),
                new RemoteStepExecutor("render_video", mediaJobs, clock)));
        WorkflowServiceImpl lenient = new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository,
                withUndeclaredType,
                new WorkflowWriteAccess(workflowRepository, withUndeclaredType,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                        CatalogFixtures.messages()),
                new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
                new ServedDefinitions(workflowStepRepository, versionRepository),
                mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class), bookmarkRepository);
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "probe", "mystery_capability");

        WorkflowStepView added = lenient.addStep(ANA, workflow.getId(), renderReading("anything.bin", false));

        assertThat(added.stepOrder()).isEqualTo(3);
    }

    @Test
    void anEmptyStringClearsNameAndInputRef() {
        Workflow workflow = stored(draft(ANA, false));
        WorkflowStep step = withSteps(workflow, "echo", "echo").get(1);
        step.edit("Say hi", "{\"label\":\"x\"}", "{step:1.output}");

        WorkflowStepView edited = service.updateStep(ANA, workflow.getId(), step.getId(), new StepEdit("", null, ""));

        assertThat(step.getName()).isNull();
        assertThat(step.getInputRef()).isNull();
        assertThat(step.getConfig()).isEqualTo("{\"label\":\"x\"}");
        assertThat(edited.stepOrder()).isEqualTo(2);
    }

    @Test
    void aNullFieldLeavesTheStepUnchanged() {
        Workflow workflow = stored(draft(ANA, false));
        WorkflowStep step = withSteps(workflow, "echo", "echo").get(1);
        step.edit("Say hi", "{\"label\":\"x\"}", "{step:1.output}");

        service.updateStep(ANA, workflow.getId(), step.getId(), new StepEdit(null, "{\"profile\":\"standard\"}", null));

        assertThat(step.getName()).isEqualTo("Say hi");
        assertThat(step.getInputRef()).isEqualTo("{step:1.output}");
        assertThat(step.getConfig()).isEqualTo("{\"profile\":\"standard\"}");
        assertThat(step.getType()).isEqualTo("echo");
    }

    @Test
    void aStepOfAnotherWorkflowIsNotFound() {
        Workflow mine = stored(draft(ANA, false));
        withSteps(mine, "echo");
        Workflow theirs = draft(ANA, false);
        WorkflowStep foreign = withSteps(theirs, "echo").get(0);

        assertThatThrownBy(() -> service.updateStep(ANA, mine.getId(), foreign.getId(), new StepEdit("x", null, null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.updateStep(ANA, mine.getId(), UUID.randomUUID(),
                new StepEdit("x", null, null))).isInstanceOf(NotFoundException.class);
        assertThat(foreign.getName()).isEqualTo("s1");
    }

    @Test
    void theThirtyTwoThousandSevenHundredSixtyEighthStepIsRefused() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow);
        when(workflowStepRepository.findMaxStepOrder(workflow.getId())).thenReturn((int) Short.MAX_VALUE);

        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", null, null)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getDetail().code()).isEqualTo("workflow.definitionStep.tooMany"));
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void aConfigThatIsNotAnObjectIsRefusedNamingConfig() {
        Workflow workflow = stored(draft(ANA, false));
        WorkflowStep step = withSteps(workflow, "echo").get(0);

        for (String config : List.of("[1,2]", "\"text\"", "7", "{broken", "")) {
            assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", null, config)))
                    .isInstanceOfSatisfying(UnprocessableEntityException.class,
                            e -> assertThat(e.getErrors()).containsOnlyKeys("config"));
            assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), step.getId(),
                    new StepEdit(null, config, null)))
                    .isInstanceOfSatisfying(UnprocessableEntityException.class,
                            e -> assertThat(e.getErrors()).containsOnlyKeys("config"));
        }
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void aConfigOverTheCapIsRefusedAndOneAtTheCapIsAccepted() {
        Workflow workflow = stored(draft(ANA, false));
        WorkflowStep step = withSteps(workflow, "echo").get(0);
        String atCap = configOfLength(CONFIG_CAP);
        String overCap = configOfLength(CONFIG_CAP + 1);

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), step.getId(),
                new StepEdit(null, overCap, null)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getErrors()).containsOnlyKeys("config"));
        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", null, overCap)))
                .isInstanceOf(UnprocessableEntityException.class);

        service.updateStep(ANA, workflow.getId(), step.getId(), new StepEdit(null, atCap, null));
        assertThat(step.getConfig()).hasSize(CONFIG_CAP);
        service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", null, atCap));
    }

    private static String configOfLength(int length) {
        String frame = "{\"a\":\"\"}";
        return "{\"a\":\"" + "x".repeat(length - frame.length()) + "\"}";
    }

    @Test
    void editingAConfigWhoseOutputInputsReadALaterStepIsRefusedAndNothingIsSaved() {
        Workflow workflow = stored(draft(ANA, false));
        WorkflowStep step = withSteps(workflow, "probe", "extract_audio", "extract_audio").get(1);
        String reading = "{\"outputInputs\":[{\"stepOrder\":3,\"outputName\":\"a.wav\",\"inputKey\":\"a\"}]}";

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), step.getId(),
                new StepEdit("renamed", reading, null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].config"));

        assertThat(step.getConfig()).isNull();
        assertThat(step.getName()).isEqualTo("s2");
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void createDraftWithStepsStoresAPrivateDraftWithTheStepsInOrder() {
        UUID ownerId = UUID.randomUUID();
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createDraft(ownerId, "From example", List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("second", "echo", "{step:1.field}")));

        assertThat(created.ownerId()).isEqualTo(ownerId);
        assertThat(created.visibility()).isEqualTo(WorkflowVisibility.PRIVATE);
        assertThat(created.status()).isEqualTo("draft");
        assertThat(created.steps()).extracting(step -> step.stepOrder()).containsExactly(1, 2);
    }

    @Test
    void createDraftWithStepsRejectsAnUnknownStepTypeAndSavesNothing() {
        assertThatThrownBy(() -> service.createDraft(UUID.randomUUID(), "Bad", List.of(
                new NewWorkflowStep("first", "image.gen", null))))
                .isInstanceOf(ConstraintViolationException.class);

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void createWorkflowAssignsStepOrderByListPosition() {
        UUID ownerId = UUID.randomUUID();
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(ownerId, "Two Steps", true, List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("second", "echo", "{step:1.field}")));

        assertThat(created.ownerId()).isEqualTo(ownerId);
        assertThat(created.visibility()).isEqualTo(WorkflowVisibility.PUBLIC);
        assertThat(created.steps()).extracting(step -> step.stepOrder()).containsExactly(1, 2);
    }

    @Test
    void createWorkflowRejectsAnUnknownStepTypeNamingItsPositionAndSavesNothing() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("second", "transcode", null),
                new NewWorkflowStep("third", "fail", null),
                new NewWorkflowStep("fourth", "demucs-typo", null));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Bad", false, steps))
                .isInstanceOf(ConstraintViolationException.class)
                .satisfies(e -> assertThat(((ConstraintViolationException) e).getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactlyInAnyOrder(
                                "steps[1].type unknown capability 'transcode'; allowed: APPROVAL_CHECKPOINT, align_audio, "
                                        + "caption_burn, clean_overlay, compose_dub, compose_sales_dub, "
                                        + "concat_video, contact_sheet, "
                                        + "derive, detect_shots, echo, extract_audio, fail, fetch_video, flip, "
                                        + "generate_keyframe, generate_script, "
                                        + "generate_speech, generate_storyboard, generate_video, grade_match, "
                                        + "ingest_image, ingest_video, inspect, lipsync_video, probe, qa.review, "
                                        + "reframe, render_video, separate_audio, still, timeline_audio, transcribe",
                                "steps[3].type unknown capability 'demucs-typo'; allowed: APPROVAL_CHECKPOINT, "
                                        + "align_audio, caption_burn, clean_overlay, compose_dub, "
                                        + "compose_sales_dub, concat_video, "
                                        + "contact_sheet, derive, detect_shots, echo, extract_audio, fail, "
                                        + "fetch_video, flip, generate_keyframe, "
                                        + "generate_script, generate_speech, generate_storyboard, generate_video, "
                                        + "grade_match, ingest_image, ingest_video, inspect, lipsync_video, probe, "
                                        + "qa.review, reframe, render_video, separate_audio, still, timeline_audio, "
                                        + "transcribe"));

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void aMemberCannotSaveTheFreeHearingStepOnlyTheServerUses() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("sound", "extract_audio", null),
                new NewWorkflowStep("hear", "hear_speech", null, "{\"language\":\"vi\",\"outputInputs\":["
                        + "{\"stepOrder\":1,\"outputName\":\"source-audio.wav\",\"inputKey\":\"audio\"}]}"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Free", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .singleElement().satisfies(violation -> {
                            assertThat(violation.getPropertyPath()).hasToString("steps[1].type");
                            assertThat(violation.getMessage()).startsWith("unknown capability 'hear_speech'; allowed: ");
                        }));
        assertThatThrownBy(() -> service.createDraft(UUID.randomUUID(), "Free", steps))
                .isInstanceOf(ConstraintViolationException.class);

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void aMemberCannotSaveTheFreeFramesOfAClipOnlyTheServerTakes() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("clip", "ingest_video", null),
                new NewWorkflowStep("look", "clip_frames", null, "{\"atMs\":[500,1500],\"outputInputs\":["
                        + "{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"video\"}]}"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Free", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .singleElement().satisfies(violation -> {
                            assertThat(violation.getPropertyPath()).hasToString("steps[1].type");
                            assertThat(violation.getMessage()).startsWith("unknown capability 'clip_frames'; allowed: ");
                        }));
        assertThatThrownBy(() -> service.createDraft(UUID.randomUUID(), "Free", steps))
                .isInstanceOf(ConstraintViolationException.class);

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void createWorkflowAcceptsConsecutiveMediaStepsWhenTheFirstStepIsRemote() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Analyze media", false, List.of(
                new NewWorkflowStep("Inspect media", "probe", null),
                new NewWorkflowStep("Extract audio", "extract_audio", null)));

        assertThat(created.steps()).extracting(step -> step.type())
                .containsExactly("probe", "extract_audio");
        assertThat(created.steps()).extracting(step -> step.mode())
                .containsExactly("remote", "remote");
    }

    @Test
    void createWorkflowRejectsARemoteStepWhenTheWorkflowStartsInline() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("extract", "extract_audio", null));

        assertThatThrownBy(() -> service.createWorkflow(
                UUID.randomUUID(), "Bad order", false, steps))
                .isInstanceOf(ConstraintViolationException.class)
                .hasMessageContaining("workflow must start with a media step");

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void createWorkflowAcceptsAProviderStepAfterAnInlineStepBecauseItNeedsNoUploadedFile() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Script from text", false, List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("script", "generate_script", null),
                new NewWorkflowStep("storyboard", "generate_storyboard", null),
                new NewWorkflowStep("clip", "generate_video", null)));

        assertThat(created.steps()).extracting(step -> step.type())
                .containsExactly("echo", "generate_script", "generate_storyboard", "generate_video");
    }

    @Test
    void createWorkflowAcceptsAMediaFirstStepFollowedByInlineSteps() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Media first", false, List.of(
                new NewWorkflowStep("first", "probe", null),
                new NewWorkflowStep("second", "echo", null)));

        assertThat(created.steps()).extracting(step -> step.type()).containsExactly("probe", "echo");
        assertThat(created.steps()).extracting(step -> step.mode()).containsExactly("remote", "inline");
    }

    @Test
    void createWorkflowRefusesARemoteStepBehindAnInlineFirstStepAtThatStepsType() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("second", "probe", null));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Bad order", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].type"));

        verify(workflowRepository, never()).save(any());
    }

    @Test
    void createWorkflowKeepsTheOutputInputsAStepDeclaresOnEarlierSteps() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        String config = "{\"label\":\"x\",\"profile\":\"vertical_ad_v1\",\"outputInputs\":["
                + "{\"stepOrder\":2,\"outputName\":\"source-audio.wav\",\"inputKey\":\"audio\"},"
                + "{\"stepOrder\":1,\"outputName\":\"video-details.json\",\"inputKey\":\"details\","
                + "\"optional\":true}]}";

        service.createWorkflow(UUID.randomUUID(), "Declared inputs", false, List.of(
                new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("extract", "extract_audio", null),
                new NewWorkflowStep("compose", "render_video", null, config)));

        org.mockito.ArgumentCaptor<List<WorkflowStep>> saved = org.mockito.ArgumentCaptor.captor();
        verify(workflowStepRepository).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(WorkflowStep::getConfig).containsExactly(null, null, config);
    }

    @Test
    void createWorkflowRefusesAnOutputInputsEntryThatIsNotAnEarlierStepOrNotWellFormedAtThatStepsConfig() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("probe", "probe", null),
                remote("self", "[" + entry("2", "\"a.wav\"", "\"a\"") + "]"),
                remote("forward", "[" + entry("5", "\"x.wav\"", "\"x\"") + "]"),
                remote("order zero", "[" + entry("0", "\"x.wav\"", "\"x\"") + "]"),
                remote("order text", "[" + entry("\"1\"", "\"x.wav\"", "\"x\"") + "]"),
                remote("no name", "[{\"stepOrder\":1,\"inputKey\":\"x\"}]"),
                remote("blank key", "[" + entry("1", "\"x.wav\"", "\" \"") + "]"),
                remote("not an entry", "[\"step:1/x.wav\"]"),
                remote("not a list", "{\"stepOrder\":1}"),
                remote("empty", "[]"),
                remote("optional text", "[{\"stepOrder\":1,\"outputName\":\"x.wav\",\"inputKey\":\"x\","
                        + "\"optional\":\"yes\"}]"),
                new NewWorkflowStep("not json", "extract_audio", null, "{outputInputs"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Bad inputs", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactlyInAnyOrder("steps[1].config", "steps[2].config", "steps[3].config",
                                "steps[4].config", "steps[5].config", "steps[6].config", "steps[7].config",
                                "steps[8].config", "steps[9].config", "steps[10].config", "steps[11].config"));

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void createWorkflowRefusesAStepWhoseOutputInputsPointForwardNamingThatStep() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("extract", "extract_audio", null),
                remote("transcribe", "[" + entry("5", "\"source-audio.wav\"", "\"audio\"") + "]"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Forward", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactly("steps[2].config outputInputs reads step 5, which does not run before "
                                + "step 3"));

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void createWorkflowRefusesTwoOutputInputsEntriesWithOneInputKeyAtThatStepsConfig() {
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("extract", "extract_audio", null),
                remote("compose", "[" + entry("1", "\"a.wav\"", "\"music\"") + ","
                        + entry("2", "\"b.wav\"", "\"music\"") + "]"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Duplicate", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactly("steps[2].config outputInputs gives input key 'music' twice"));

        verify(workflowRepository, never()).save(any());
    }

    @Test
    void createWorkflowRefusesOutputInputsOnAStepThatDoesNotRunRemotelyAtThatStepsConfig() {
        String config = "{\"outputInputs\":[" + entry("1", "\"a.wav\"", "\"a\"") + "]}";
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("probe", "probe", null),
                new NewWorkflowStep("echo", "echo", null, config),
                new NewWorkflowStep("review", "APPROVAL_CHECKPOINT", null, config),
                new NewWorkflowStep("no inputs", "echo", null, "{\"label\":\"x\"}"));

        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Inline inputs", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactlyInAnyOrder(
                                "steps[1].config only a remote step reads outputInputs; 'echo' runs inline",
                                "steps[2].config only a remote step reads outputInputs; 'APPROVAL_CHECKPOINT' "
                                        + "runs inline"));

        verify(workflowRepository, never()).save(any());
    }

    @SuppressWarnings("unchecked")
    private WorkflowServiceImpl serviceKnowingImageGen() {
        org.springframework.beans.factory.ObjectProvider<StepExecutor> others =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        MediaJobs media = mock(MediaJobs.class);
        ImageGenStepExecutor imageGen = new ImageGenStepExecutor(
                mock(com.flowcortex.llm.api.image.ImageGeneration.class), media, new ImageGenProperties(41943040L),
                DubFixtures.dub(), others);
        StepExecutorRegistry imageRegistry = new StepExecutorRegistry(List.of(new EchoStepExecutor(),
                new IngestStepExecutor("ingest_image", "image/", "image", media), imageGen));
        CapabilityModels imageModels = types -> Map.of("image.gen", List.of(
                new ModelOption("imagen-4", "fal", null, null, null),
                new ModelOption("nano-banana", "fal", null, null, null)));
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository, imageRegistry,
                new WorkflowWriteAccess(workflowRepository, imageRegistry,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                        CatalogFixtures.messages(), imageModels),
                new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
                new ServedDefinitions(workflowStepRepository, versionRepository),
                mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class), bookmarkRepository);
    }

    private static final String IMAGE_FROM_STEP_1 = "{\"model\":\"nano-banana\",\"aspectRatio\":\"auto\","
            + "\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"image\",\"inputKey\":\"ref\"}]}";

    @Test
    void createWorkflowAcceptsAnImageGenStepAloneAndAfterAnIngestStepReadingItsImage() {
        WorkflowServiceImpl imageService = serviceKnowingImageGen();

        WorkflowView alone = imageService.createWorkflow(UUID.randomUUID(), "Draw", false, List.of(
                new NewWorkflowStep("draw", "image.gen", null, "{\"model\":\"imagen-4\",\"prompt\":\"a fox\"}")));
        WorkflowView remix = imageService.createWorkflow(UUID.randomUUID(), "Remix", false, List.of(
                new NewWorkflowStep("upload", "ingest_image", null),
                new NewWorkflowStep("remix", "image.gen", null, IMAGE_FROM_STEP_1)));

        assertThat(alone.steps()).extracting(step -> step.type()).containsExactly("image.gen");
        assertThat(remix.steps()).extracting(step -> step.type()).containsExactly("ingest_image", "image.gen");
    }

    @Test
    void createWorkflowRefusesABadImageGenConfigAtThatStepsConfigWithTheRuleMessage() {
        WorkflowServiceImpl imageService = serviceKnowingImageGen();
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("a", "image.gen", null, "{}"),
                new NewWorkflowStep("b", "image.gen", null, "{\"model\":\"imagen-4\",\"seed\":5}"),
                new NewWorkflowStep("c", "image.gen", null, "{\"model\":\"dall-e\"}"),
                new NewWorkflowStep("d", "image.gen", null, "{\"model\":\"nano-banana\",\"numImages\":5}"),
                new NewWorkflowStep("e", "image.gen", null, "{\"model\":\"nano-banana\",\"tier\":\"cheap\"}"));

        assertThatThrownBy(() -> imageService.createWorkflow(UUID.randomUUID(), "Bad", false, steps))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .satisfiesExactlyInAnyOrder(
                                message -> assertThat(message).isEqualTo("steps[0].config model: REQUIRED"),
                                message -> assertThat(message).startsWith("steps[1].config seed: NOT_TAKEN"),
                                message -> assertThat(message).startsWith("steps[2].config model: NOT_IN_LIST (")
                                        .doesNotContain("dall-e"),
                                message -> assertThat(message)
                                        .isEqualTo("steps[3].config numImages: OUT_OF_RANGE 1 to 4"),
                                message -> assertThat(message).startsWith("steps[4].config tier: NOT_TAKEN")));

        verify(workflowRepository, never()).save(any());
    }

    @Test
    void appendingAnImageGenStepWithABadConfigIsRefusedAtStepsConfig() {
        WorkflowServiceImpl imageService = serviceKnowingImageGen();
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "echo");

        assertThatThrownBy(() -> imageService.addStep(ANA, workflow.getId(),
                new NewStep(null, "image.gen", null, "{\"model\":\"nano-banana-pro\",\"numImages\":2}")))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .satisfiesExactly(message -> assertThat(message)
                                .startsWith("steps[1].config numImages: NOT_TAKEN")));
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void anInlineTypeThatIsNotImageGenStillRefusesOutputInputsAndTheAllowedListNamesImageGen() {
        WorkflowServiceImpl imageService = serviceKnowingImageGen();
        String config = "{\"outputInputs\":[" + entry("1", "\"image\"", "\"a\"") + "]}";

        assertThatThrownBy(() -> imageService.createWorkflow(UUID.randomUUID(), "Mixed", false, List.of(
                new NewWorkflowStep("upload", "ingest_image", null),
                new NewWorkflowStep("say", "echo", null, config),
                new NewWorkflowStep("odd", "image-gen", null))))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .containsExactlyInAnyOrder(
                                "steps[1].config only a remote step reads outputInputs; 'echo' runs inline",
                                "steps[2].type unknown capability 'image-gen'; allowed: APPROVAL_CHECKPOINT, echo, "
                                        + "image.gen, ingest_image, qa.review"));
    }

    private static final String PROBE_FROM_STEP_1 =
            "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"media\"}]}";
    private static final String NEEDS_UPLOAD =
            "'probe' needs an uploaded file, so the workflow must start with a media step";
    private static final String AFTER_INGEST =
            "'probe' follows an ingest step, so it must read the file through outputInputs";

    @Test
    void createWorkflowAcceptsAMediaStepThatReadsTheFileOfALinkStepThroughOutputInputs() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Link then probe", false, List.of(
                new NewWorkflowStep("fetch", "fetch_video", null),
                new NewWorkflowStep("probe", "probe", null, PROBE_FROM_STEP_1)));

        assertThat(created.steps()).extracting(step -> step.type()).containsExactly("fetch_video", "probe");
    }

    @Test
    void createWorkflowAcceptsAMediaStepThatReadsTheFileOfAnIngestStepThroughOutputInputs() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Upload then probe", false, List.of(
                new NewWorkflowStep("ingest", "ingest_video", null),
                new NewWorkflowStep("probe", "probe", null, PROBE_FROM_STEP_1)));

        assertThat(created.steps()).extracting(step -> step.type()).containsExactly("ingest_video", "probe");
    }

    @Test
    void createWorkflowRefusesAMediaStepAfterATextStepEvenWhenItNamesThatStepInOutputInputs() {
        assertRefusedAll(List.of("steps[1].type " + NEEDS_UPLOAD,
                        "steps[1].config outputInputs reads 'video' from step 1, which records no files"),
                new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("probe", "probe", null, PROBE_FROM_STEP_1));
    }

    @Test
    void createWorkflowRefusesAMediaStepAfterALinkStepWithoutOutputInputs() {
        assertRefused("steps[1].type", NEEDS_UPLOAD,
                new NewWorkflowStep("fetch", "fetch_video", null),
                new NewWorkflowStep("probe", "probe", null));
    }

    @Test
    void createWorkflowRefusesAMediaStepAfterAnIngestStepWithoutOutputInputs() {
        assertRefused("steps[1].type", AFTER_INGEST,
                new NewWorkflowStep("ingest", "ingest_video", null),
                new NewWorkflowStep("probe", "probe", null));
        assertRefused("steps[1].type", AFTER_INGEST,
                new NewWorkflowStep("ingest", "ingest_video", null),
                new NewWorkflowStep("probe", "probe", null, "{\"label\":\"x\"}"));
    }

    @Test
    void createWorkflowRefusesOutputInputsThatNameAnInlineTextStepAfterALinkStep() {
        String fromEcho = "{\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"video\",\"inputKey\":\"media\"}]}";

        assertRefusedAll(List.of("steps[2].type " + NEEDS_UPLOAD,
                        "steps[2].config outputInputs reads 'video' from step 2, which records no files"),
                new NewWorkflowStep("fetch", "fetch_video", null),
                new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("probe", "probe", null, fromEcho));
    }

    @Test
    void createWorkflowRefusesAFetchVideoConfigWithAnUnknownKeyOrBadQualityUnderThatStepsConfig() {
        for (String config : List.of("{\"quality\":\"4k\"}", "{\"link\":\"https://x.example/a.mp4\"}",
                "{\"url\":\"https://user:pw@cdn.example.com/a.mp4\"}")) {
            assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Bad config", false,
                    List.of(new NewWorkflowStep("fetch", "fetch_video", null, config))))
                    .isInstanceOfSatisfying(ConstraintViolationException.class, e -> {
                        assertThat(e.getConstraintViolations())
                                .extracting(violation -> violation.getPropertyPath().toString())
                                .containsExactly("steps[0].config");
                        assertThat(e.getConstraintViolations())
                                .extracting(violation -> violation.getMessage())
                                .noneMatch(message -> message.contains("pw"));
                    });
        }

        verify(workflowRepository, never()).save(any());
    }

    @Test
    void createWorkflowSavesAFetchVideoWithAValidConfig() {
        when(workflowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(workflowStepRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        String config = "{\"url\":\"https://www.tiktok.com/@a/video/1\",\"quality\":\"720p\",\"extractAudio\":false}";

        WorkflowView created = service.createWorkflow(UUID.randomUUID(), "Fetch", false,
                List.of(new NewWorkflowStep("fetch", "fetch_video", null, config)));

        assertThat(created.steps()).extracting(step -> step.type()).containsExactly("fetch_video");
    }

    private void assertRefused(String path, String message, NewWorkflowStep... steps) {
        assertRefusedAll(List.of(path + " " + message), steps);
    }

    private void assertRefusedAll(List<String> pathsAndMessages, NewWorkflowStep... steps) {
        assertThatThrownBy(() -> service.createWorkflow(UUID.randomUUID(), "Refused", false, List.of(steps)))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(e.getConstraintViolations())
                                .extracting(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                                .containsExactlyInAnyOrderElementsOf(pathsAndMessages));

        verify(workflowRepository, never()).save(any());
        verify(workflowStepRepository, never()).saveAll(any());
    }

    @Test
    void aNonOwnerCannotDeleteOrReorderSteps() {
        Workflow visible = stored(published(ANA, true));
        List<WorkflowStep> steps = withSteps(visible, "echo", "echo");
        visibleTo(BEN, visible);
        Workflow hidden = stored(draft(ANA, true));
        withSteps(hidden, "echo");

        assertThatThrownBy(() -> service.deleteStep(BEN, visible.getId(), steps.get(0).getId()))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.reorderSteps(BEN, visible.getId(),
                List.of(steps.get(1).getId(), steps.get(0).getId())))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.deleteStep(BEN, hidden.getId(), UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reorderSteps(BEN, hidden.getId(), List.of()))
                .isInstanceOf(NotFoundException.class);

        verify(workflowStepRepository, never()).deleteById(any());
        verify(workflowStepRepository, never()).parkOrders(any(), any());
        verify(workflowStepRepository, never()).setOrder(any(), anyShort());
    }

    @Test
    void deletingAStepOfAnotherWorkflowIsNotFound() {
        Workflow workflow = stored(published(ANA, false));
        withSteps(workflow, "echo");

        assertThatThrownBy(() -> service.deleteStep(ANA, workflow.getId(), UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class);

        verify(workflowStepRepository, never()).deleteById(any());
    }

    @Test
    void deletingTheMediaFirstStepUnderAFileReadingStepIsRefusedAndNothingIsSaved() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "extract_audio", "echo", "extract_audio");

        assertThatThrownBy(() -> service.deleteStep(ANA, workflow.getId(), steps.get(0).getId()))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[1].type"));

        verify(workflowStepRepository, never()).deleteById(any());
        verify(workflowStepRepository, never()).setOrder(any(), anyShort());
    }

    @Test
    void aReorderThatMovesAnOutputInputsSourceAfterItsReaderIsRefusedAndNothingIsSaved() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "extract_audio", "extract_audio");
        String config = "{\"outputInputs\":[" + entry("1", "\"a.wav\"", "\"a\"") + "]}";
        steps.set(1, new WorkflowStep(steps.get(1).getId(), workflow.getId(), (short) 2, "s2", "extract_audio", null,
                config));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);

        assertThatThrownBy(() -> service.reorderSteps(ANA, workflow.getId(),
                List.of(steps.get(1).getId(), steps.get(0).getId())))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .containsExactly("steps[0].config"));

        verify(workflowStepRepository, never()).parkOrders(any(), any());
        verify(workflowStepRepository, never()).setOrder(any(), anyShort());
    }

    @Test
    void deletingAMiddleStepCompactsTheLaterOrders() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo", "echo");
        steps.set(2, new WorkflowStep(steps.get(2).getId(), workflow.getId(), (short) 3, "s3", "echo", "{step:1.x}"));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId()))
                .thenReturn(steps, List.of(steps.get(0), steps.get(2)));

        service.deleteStep(ANA, workflow.getId(), steps.get(1).getId());

        verify(workflowStepRepository).deleteById(steps.get(1).getId());
        verify(workflowStepRepository).setOrder(steps.get(2).getId(), (short) 2);
        verify(workflowStepRepository, never()).parkOrders(any(), any());
    }

    @Test
    void aReaderOfTheDeletedStepRefusesTheDeleteNamingTheReaders() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo", "echo");
        steps.set(1, new WorkflowStep(steps.get(1).getId(), workflow.getId(), (short) 2, "s2", "echo", "{step:1}"));
        steps.set(2, new WorkflowStep(steps.get(2).getId(), workflow.getId(), (short) 3, "s3", "echo", "{step:1.a}"));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);

        assertThatThrownBy(() -> service.deleteStep(ANA, workflow.getId(), steps.get(0).getId()))
                .isInstanceOfSatisfying(ConflictException.class, e -> {
                    LocalizedMessage message = e.getDetail();
                    assertThat(message.code()).isEqualTo("workflow.definitionStep.referenced");
                    assertThat(message.getArguments()).containsExactly(1, "2, 3");
                });

        verify(workflowStepRepository, never()).deleteById(any());
    }

    @Test
    void reorderRefusesADuplicateAStaleListAndAForwardReference() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo");
        UUID first = steps.get(0).getId();
        UUID second = steps.get(1).getId();

        assertThatThrownBy(() -> service.reorderSteps(ANA, workflow.getId(), List.of(first, first)))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> service.reorderSteps(ANA, workflow.getId(), List.of(first)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.reorderSteps(ANA, workflow.getId(), List.of(first, UUID.randomUUID())))
                .isInstanceOf(ConflictException.class);

        steps.set(1, new WorkflowStep(second, workflow.getId(), (short) 2, "s2", "echo", "{step:1}"));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        assertThatThrownBy(() -> service.reorderSteps(ANA, workflow.getId(), List.of(second, first)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("WORKFLOW_STEP_ORDER_INVALID");
                    assertThat(e.getErrors()).containsKey("steps[0].inputRef");
                });

        verify(workflowStepRepository, never()).parkOrders(any(), any());
    }

    @Test
    void reorderParksAndWritesOnlyTheMovedStepsAndTheSameOrderWritesNothing() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo", "echo");
        UUID a = steps.get(0).getId();
        UUID b = steps.get(1).getId();
        UUID c = steps.get(2).getId();

        service.reorderSteps(ANA, workflow.getId(), List.of(a, b, c));
        verify(workflowStepRepository, never()).parkOrders(any(), any());

        service.reorderSteps(ANA, workflow.getId(), List.of(a, c, b));

        verify(workflowStepRepository).parkOrders(workflow.getId(), List.of(c, b));
        verify(workflowStepRepository).setOrder(c, (short) 2);
        verify(workflowStepRepository).setOrder(b, (short) 3);
        verify(workflowStepRepository, never()).setOrder(eq(a), anyShort());
    }

    private List<WorkflowStep> echoes(Workflow workflow, String[] names, String[] refs) {
        List<WorkflowStep> steps = withSteps(workflow, java.util.Collections.nCopies(names.length, "echo")
                .toArray(new String[0]));
        for (int i = 0; i < names.length; i++) {
            steps.get(i).edit(names[i], steps.get(i).getConfig(), refs[i]);
        }
        return steps;
    }

    private static void assertReferenceInvalid(Throwable e) {
        assertThat(e).isInstanceOfSatisfying(UnprocessableEntityException.class, ex -> {
            assertThat(ex.getCode()).isEqualTo("WORKFLOW_STEP_REFERENCE_INVALID");
            assertThat(ex.getErrors()).containsKey("inputRef");
        });
    }

    @Test
    void appendingAStepWithABrokenReferenceIsRefusedOnInputRefAndNothingIsSaved() {
        Workflow workflow = stored(draft(ANA, false));
        echoes(workflow, new String[] {"draft", "draft"}, new String[] {null, null});
        Workflow single = stored(draft(ANA, false));
        echoes(single, new String[] {"draft"}, new String[] {null});

        for (String ref : List.of("{step:script.text}", "{step:draft}", "{step:3}", "{step:9}", "{step: 1}")) {
            assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", ref, null)))
                    .satisfies(WorkflowServiceImplTest::assertReferenceInvalid);
        }
        assertThatThrownBy(() -> service.addStep(ANA, single.getId(), new NewStep(null, "echo", "{step:2}", null)))
                .satisfies(WorkflowServiceImplTest::assertReferenceInvalid);
        Workflow empty = stored(draft(ANA, false));
        withSteps(empty);
        assertThatThrownBy(() -> service.addStep(ANA, empty.getId(), new NewStep(null, "echo", "{step:1}", null)))
                .satisfies(WorkflowServiceImplTest::assertReferenceInvalid);

        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void editingAStepToReadALaterStepIsRefused() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = echoes(workflow, new String[] {"draft", "voice", "mix"},
                new String[] {null, null, null});

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, null, "{step:mix}")))
                .satisfies(WorkflowServiceImplTest::assertReferenceInvalid);

        assertThat(steps.get(1).getInputRef()).isNull();
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void aCleanNamedReferenceIsSavedAsWritten() {
        Workflow workflow = stored(draft(ANA, false));
        echoes(workflow, new String[] {"draft", "voice"}, new String[] {null, null});

        WorkflowStepView added = service.addStep(ANA, workflow.getId(),
                new NewStep(null, "echo", "{step:draft.title}", null));

        assertThat(added.inputRef()).isEqualTo("{step:draft.title}");
    }

    @Test
    void renamingOrClearingANameAnotherStepReadsIsAConflictNamingTheReaders() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = echoes(workflow, new String[] {"draft", "voice", "mix"},
                new String[] {null, null, "{step:draft}"});

        for (String renamed : List.of("outline", "")) {
            assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), steps.get(0).getId(),
                    new StepEdit(renamed, null, null)))
                    .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getDetail().args())
                            .containsExactly("draft", "3"));
        }
        assertThat(steps.get(0).getName()).isEqualTo("draft");
        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void renamingAStepNobodyReadsByNameIsAllowedAndKeepsPositionalReaders() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = echoes(workflow, new String[] {"draft", "voice"},
                new String[] {null, "{step:1}"});

        service.updateStep(ANA, workflow.getId(), steps.get(0).getId(), new StepEdit("outline", null, null));

        assertThat(steps.get(0).getName()).isEqualTo("outline");
        assertThat(steps.get(1).getInputRef()).isEqualTo("{step:1}");
    }

    @Test
    void appendingAStepWithANameAnotherStepReadsIsAConflict() {
        Workflow workflow = stored(draft(ANA, false));
        echoes(workflow, new String[] {"draft", "voice"}, new String[] {null, "{step:draft}"});

        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), new NewStep("draft", "echo", null, null)))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.getDetail().args())
                        .containsExactly("draft", "2"));

        verify(workflowStepRepository, never()).save(any());
    }

    @Test
    void aPreExistingBrokenReferenceDoesNotBlockAnUnrelatedWrite() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = echoes(workflow, new String[] {"a", "b"}, new String[] {null, "{step:5.output}"});

        service.updateStep(ANA, workflow.getId(), steps.get(0).getId(), new StepEdit("renamed", null, null));
        service.addStep(ANA, workflow.getId(), new NewStep(null, "echo", null, null));
        service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, "{\"label\":\"x\"}", null));
        service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, "{\"label\":\"y\"}", "{step:5.output}"));

        assertThat(steps.get(1).getInputRef()).isEqualTo("{step:5.output}");
        assertThat(steps.get(1).getConfig()).isEqualTo("{\"label\":\"y\"}");
    }

    @Test
    void listingThirtyWorkflowsReadsTheSavedIdsOnceAndNeverPerWorkflow() {
        List<Workflow> owned = java.util.stream.IntStream.range(0, 30).mapToObj(i -> draft(ANA, false)).toList();
        when(workflowRepository.findAllVisibleTo(ANA)).thenReturn(owned);
        when(bookmarkRepository.findBookmarkedIds(ANA))
                .thenReturn(java.util.Set.of(owned.get(3).getId(), owned.get(29).getId()));

        List<WorkflowView> views = service.listVisibleWorkflows(ANA);

        assertThat(views).hasSize(30);
        assertThat(views).filteredOn(WorkflowView::bookmarked).extracting(WorkflowView::id)
                .containsExactlyInAnyOrder(owned.get(3).getId(), owned.get(29).getId());
        verify(bookmarkRepository, org.mockito.Mockito.times(1)).findBookmarkedIds(ANA);
        verify(bookmarkRepository, never()).existsByUserIdAndWorkflowId(any(), any());
    }

    @Test
    void theDetailReadAsksOnlyWhetherThisWorkflowIsSaved() {
        Workflow workflow = draft(ANA, false);
        visibleTo(ANA, workflow);
        when(bookmarkRepository.existsByUserIdAndWorkflowId(ANA, workflow.getId())).thenReturn(true);

        assertThat(service.getVisibleWorkflow(ANA, workflow.getId()).bookmarked()).isTrue();
        verify(bookmarkRepository, never()).findBookmarkedIds(any());
    }

    private final CapabilityModels models = mock(CapabilityModels.class);
    private final WorkflowServiceImpl pinning = new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository,
            registry,
            new WorkflowWriteAccess(workflowRepository, registry,
                    Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                    CatalogFixtures.messages(), models),
            new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
            new ServedDefinitions(workflowStepRepository, versionRepository),
            mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class), bookmarkRepository);

    private void echoOffers(String... modelKeys) {
        when(models.runnable(any())).thenReturn(Map.of("echo", java.util.Arrays.stream(modelKeys)
                .map(key -> new ModelOption(key, "fal", null, null, null)).toList()));
    }

    private static void assertLocked(Throwable e, String code, String field, Object... args) {
        assertThat(e).isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
            assertThat(refused.getCode()).isEqualTo("CAPABILITY_LOCKED");
            assertThat(refused.getErrors()).containsOnlyKeys(field);
            assertThat(refused.getDetail().code()).isEqualTo(code);
            assertThat(refused.getDetail().args()).containsExactly(args);
        });
    }

    @Test
    void updateStepRefusesAnotherTypeAndSavesNothing() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo");

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit("renamed", "{\"x\":1}", null, "fail")))
                .satisfies(e -> assertLocked(e, "workflow.capabilityLocked", "type", "s2", "echo", "fail"));

        verify(workflowStepRepository, never()).save(any());
        assertThat(steps.get(1).getName()).isEqualTo("s2");
        assertThat(steps.get(1).getType()).isEqualTo("echo");
    }

    @Test
    void updateStepNamesAnUnnamedStepByItsOrder() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo");
        steps.get(1).edit(null, null, null);

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, null, null, "fail")))
                .satisfies(e -> assertLocked(e, "workflow.capabilityLocked", "type", "#2", "echo", "fail"));
    }

    @Test
    void updateStepAcceptsTheStoredTypeSentAgain() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo");

        WorkflowStepView view = service.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit("Hello", null, null, "echo"));

        assertThat(view.name()).isEqualTo("Hello");
        assertThat(view.type()).isEqualTo("echo");
    }

    @Test
    void updateStepLockRunsAfterTheAuthorCheck() {
        WorkflowServiceImpl driveService = serviceKnowingConnectorCalls();
        Workflow workflow = stored(published(ANA, true));
        List<WorkflowStep> steps = withEchoThenDriveReadStep(workflow);

        assertThatThrownBy(() -> driveService.updateStep(Caller.admin(CLEO), workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, null, null, "echo")))
                .satisfies(e -> assertStatus(e, HttpStatus.FORBIDDEN))
                .satisfies(e -> assertThat(((ResponseStatusException) e).getDetailMessageCode())
                        .isEqualTo("workflow.notOwner"));
        verify(workflowStepRepository, never()).save(any());
    }

    private static final String TRANSLATE_CHILD = "{\"child\":{\"type\":\"translate\"},\"concurrency\":3}";

    private List<WorkflowStep> withIterateStep(Workflow workflow) {
        List<WorkflowStep> steps = List.of(new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "Loop",
                "iterate", null, TRANSLATE_CHILD));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(workflowStepRepository.findMaxStepOrder(workflow.getId())).thenReturn(1);
        when(workflowStepRepository.findById(steps.get(0).getId())).thenReturn(Optional.of(steps.get(0)));
        return steps;
    }

    @Test
    void updateStepRefusesAnotherIterateChild() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withIterateStep(workflow);

        assertThatThrownBy(() -> service.updateStep(ANA, workflow.getId(), steps.get(0).getId(),
                new StepEdit(null, "{\"child\":{\"type\":\"tts\"}}", null)))
                .satisfies(e -> assertLocked(e, "workflow.capabilityLocked.child", "config", "Loop", "translate",
                        "tts"));

        verify(workflowStepRepository, never()).save(any());
        assertThat(steps.get(0).getConfig()).isEqualTo(TRANSLATE_CHILD);
    }

    @Test
    void updateStepKeepsAnIterateChildWhenOnlyOtherSettingsChange() {
        StepExecutorRegistry iterating = new StepExecutorRegistry(List.of(new EchoStepExecutor(),
                new IterateStepExecutor(mock(com.flowcortex.workflow.infrastructure.RunStepRepository.class))));
        WorkflowServiceImpl iterateService = new WorkflowServiceImpl(trash, workflowRepository, workflowStepRepository,
                iterating,
                new WorkflowWriteAccess(workflowRepository, iterating,
                        Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                        CatalogFixtures.messages()),
                new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
                new ServedDefinitions(workflowStepRepository, versionRepository),
                mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class), bookmarkRepository);
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = List.of(new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "Loop",
                "iterate", null, "{\"child\":{\"type\":\"echo\"},\"concurrency\":3}"));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(workflowStepRepository.findById(steps.get(0).getId())).thenReturn(Optional.of(steps.get(0)));

        iterateService.updateStep(ANA, workflow.getId(), steps.get(0).getId(),
                new StepEdit(null, "{\"child\":{\"type\":\"echo\"},\"concurrency\":5}", null));

        assertThat(steps.get(0).getConfig()).contains("\"concurrency\":5");
    }

    @Test
    void updateStepKeepsAStalePinWhenTheConfigIsUnchanged() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo");
        steps.get(0).edit("s1", "{\"model\":\"veo-3\"}", null);

        pinning.updateStep(ANA, workflow.getId(), steps.get(0).getId(), new StepEdit("renamed", null, null));
        pinning.updateStep(ANA, workflow.getId(), steps.get(0).getId(),
                new StepEdit(null, "{\"model\":\"veo-3\"}", null));

        assertThat(steps.get(0).getName()).isEqualTo("renamed");
        verifyNoInteractions(models);
    }

    @Test
    void updateStepJudgesAChangedPin() {
        Workflow workflow = stored(draft(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo");
        steps.get(1).edit("s2", "{\"model\":\"seedance-1-pro\"}", null);
        echoOffers("seedance-1-pro");

        assertThatThrownBy(() -> pinning.updateStep(ANA, workflow.getId(), steps.get(1).getId(),
                new StepEdit(null, "{\"model\":\"veo-3\"}", null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(e.getConstraintViolations())
                                .extracting(v -> v.getPropertyPath() + " " + v.getMessage())
                                .containsExactly("steps[1].config model: MODEL_NOT_RUNNABLE (seedance-1-pro)"));

        verify(workflowStepRepository, never()).save(any());
        assertThat(steps.get(1).getConfig()).isEqualTo("{\"model\":\"seedance-1-pro\"}");
    }

    @Test
    void addStepJudgesAPin() {
        Workflow workflow = stored(draft(ANA, false));
        withSteps(workflow, "echo");
        echoOffers("seedance-1-pro");

        pinning.addStep(ANA, workflow.getId(), new NewStep("ok", "echo", null, "{\"model\":\"seedance-1-pro\"}"));
        assertThatThrownBy(() -> pinning.addStep(ANA, workflow.getId(),
                new NewStep("bad", "echo", null, "{\"model\":\"nope\"}")))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(e.getConstraintViolations())
                                .extracting(v -> v.getPropertyPath().toString()).containsExactly("steps[1].config"));

        verify(workflowStepRepository, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    void createWorkflowJudgesPins() {
        echoOffers("seedance-1-pro");

        assertThatThrownBy(() -> pinning.createWorkflow(UUID.randomUUID(), "W", false,
                List.of(new NewWorkflowStep("a", "echo", null, "{\"model\":\"seedance-1-pro\"}"),
                        new NewWorkflowStep("b", "echo", null, "{\"tier\":\"standard\"}"))))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(e.getConstraintViolations())
                                .extracting(v -> v.getPropertyPath() + " " + v.getMessage())
                                .containsExactly("steps[1].config tier: TIER_NOT_OFFERED (none)"));
        assertThatThrownBy(() -> pinning.createDraft(UUID.randomUUID(), "W",
                List.of(new NewWorkflowStep("a", "echo", null, "{\"model\":\"nope\"}"))))
                .isInstanceOf(ConstraintViolationException.class);

        verify(workflowRepository, never()).save(any());
    }

    @Test
    void reorderAndDeleteDoNotJudgePins() {
        Workflow workflow = stored(published(ANA, false));
        List<WorkflowStep> steps = withSteps(workflow, "echo", "echo", "echo");
        steps.get(0).edit("s1", "{\"model\":\"veo-3\"}", null);
        UUID a = steps.get(0).getId();
        UUID b = steps.get(1).getId();
        UUID c = steps.get(2).getId();

        pinning.reorderSteps(ANA, workflow.getId(), List.of(a, c, b));
        pinning.deleteStep(ANA, workflow.getId(), c);

        verifyNoInteractions(models);
    }

    private static NewWorkflowStep remote(String name, String outputInputs) {
        return new NewWorkflowStep(name, "extract_audio", null, "{\"outputInputs\":" + outputInputs + "}");
    }

    private static String entry(String stepOrder, String outputName, String inputKey) {
        return "{\"stepOrder\":" + stepOrder + ",\"outputName\":" + outputName + ",\"inputKey\":" + inputKey + "}";
    }
}
