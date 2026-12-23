package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InvalidStepPositionException;
import com.flowcortex.workflow.api.NewStep;
import com.flowcortex.workflow.api.WorkflowStepView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowVersionRepository;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** {@link WorkflowServiceImpl#addStep} with a {@code position}. */
class WorkflowStepInsertTest {

    private static final UUID ANA = UUID.randomUUID();

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowStepRepository stepRepository = mock(WorkflowStepRepository.class);
    private final WorkflowVersionRepository versionRepository = mock(WorkflowVersionRepository.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
    private final WorkflowWriteAccess writeAccess = new WorkflowWriteAccess(workflowRepository, registry,
            Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
            CatalogFixtures.messages());
    private final WorkflowServiceImpl service = new WorkflowServiceImpl(mock(WorkflowTrash.class),
            workflowRepository, stepRepository, registry, writeAccess,
            new VersionWriter(versionRepository, workflowRepository, stepRepository),
            new ServedDefinitions(stepRepository, versionRepository),
            mock(com.flowcortex.workflow.api.WorkflowCostEstimator.class),
            mock(com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository.class));

    private final Workflow workflow = new Workflow(UUID.randomUUID(), ANA, "W", false);

    /** Three echo steps named s1 to s3 whose input references are {@code refs} (null for none). */
    private List<WorkflowStep> threeSteps(String... refs) {
        List<WorkflowStep> steps = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            steps.add(new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) (i + 1), "s" + (i + 1), "echo",
                    refs.length > i ? refs[i] : null));
        }
        when(workflowRepository.findByIdAndDeletedAtIsNull(workflow.getId())).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(stepRepository.findMaxStepOrder(workflow.getId())).thenReturn(3);
        when(stepRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return steps;
    }

    private static NewStep at(Integer position, String inputRef) {
        return new NewStep("X", "echo", inputRef, null, position);
    }

    @Test
    void insertInTheMiddleMovesTheLaterStepsUpOneAndTakesTheOrder() {
        List<WorkflowStep> steps = threeSteps();

        WorkflowStepView created = service.addStep(ANA, workflow.getId(), at(2, null));

        assertThat(created.stepOrder()).isEqualTo(2);
        verify(stepRepository).parkOrders(workflow.getId(), List.of(steps.get(1).getId(), steps.get(2).getId()));
        verify(stepRepository).setOrder(steps.get(1).getId(), (short) 3);
        verify(stepRepository).setOrder(steps.get(2).getId(), (short) 4);
        verify(stepRepository, never()).setOrder(org.mockito.ArgumentMatchers.eq(steps.get(0).getId()), anyShort());
        ArgumentCaptor<WorkflowStep> saved = ArgumentCaptor.forClass(WorkflowStep.class);
        verify(stepRepository).save(saved.capture());
        assertThat(saved.getValue().getStepOrder()).isEqualTo((short) 2);
    }

    @Test
    void thePositionAfterTheLastStepAppendsWithoutMovingAnything() {
        threeSteps();

        WorkflowStepView created = service.addStep(ANA, workflow.getId(), at(4, null));

        assertThat(created.stepOrder()).isEqualTo(4);
        verify(stepRepository, never()).parkOrders(any(), any());
        verify(stepRepository, never()).setOrder(any(), anyShort());
    }

    @Test
    void aPositionBelowOneOrBeyondTheNextOrderIsRefusedAndNothingIsSaved() {
        threeSteps();

        for (int position : new int[] {0, -1, 5}) {
            assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), at(position, null)))
                    .isInstanceOfSatisfying(InvalidStepPositionException.class, e -> assertThat(e.detail().code())
                            .isEqualTo("workflow.definitionStep.positionInvalid"));
        }

        verify(stepRepository, never()).save(any());
        verify(stepRepository, never()).parkOrders(any(), any());
    }

    @Test
    void anAdminMayInsertToo() {
        List<WorkflowStep> steps = threeSteps();

        WorkflowStepView created = service.addStep(Caller.admin(UUID.randomUUID()), workflow.getId(), at(1, null));

        assertThat(created.stepOrder()).isEqualTo(1);
        verify(stepRepository).setOrder(steps.get(0).getId(), (short) 2);
    }

    @Test
    void aFieldReferenceToAMovedStepFollowsIt() {
        List<WorkflowStep> steps = threeSteps(null, null, "{step:2.title}");

        service.addStep(ANA, workflow.getId(), at(2, null));

        assertThat(steps.get(2).getInputRef()).isEqualTo("{step:3.title}");
    }

    @Test
    void aReferenceToAnEarlierStepStaysAsItWas() {
        List<WorkflowStep> steps = threeSteps(null, null, "{step:1.title}");

        service.addStep(ANA, workflow.getId(), at(2, null));

        assertThat(steps.get(2).getInputRef()).isEqualTo("{step:1.title}");
    }

    @Test
    void insertingBeforeAMediaFirstStepIsRefusedAtStepsOneTypeAndNothingChanges() {
        List<WorkflowStep> steps = List.of(
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 1, "first", "probe", null),
                new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) 2, "second", "probe", null));
        when(workflowRepository.findByIdAndDeletedAtIsNull(workflow.getId())).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(steps);
        when(stepRepository.findMaxStepOrder(workflow.getId())).thenReturn(2);

        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), at(1, null)))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> assertThat(e.getConstraintViolations())
                        .extracting(violation -> violation.getPropertyPath().toString())
                        .contains("steps[1].type"));

        verify(stepRepository, never()).save(any());
        verify(stepRepository, never()).parkOrders(any(), any());
        verify(stepRepository, never()).setOrder(any(), anyShort());
    }

    @Test
    void aNewStepReadingAStepAtOrAfterItsOwnPositionIsRefused() {
        threeSteps();

        assertThatThrownBy(() -> service.addStep(ANA, workflow.getId(), at(2, "{step:2}")))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("WORKFLOW_STEP_REFERENCE_INVALID"));

        verify(stepRepository, never()).save(any());
        verify(stepRepository, never()).parkOrders(any(), any());
    }
}
