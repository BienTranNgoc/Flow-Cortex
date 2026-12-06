package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.CapabilityModels;
import com.flowcortex.llm.api.ModelOption;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.ProductVideoWorkflow;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** {@link WorkflowWriteAccess#requireOwned}. */
class WorkflowWriteAccessTest {

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowWriteAccess access = new WorkflowWriteAccess(workflowRepository,
            new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC()),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final CapabilityModels models = mock(CapabilityModels.class);
    private final WorkflowWriteAccess pinning = new WorkflowWriteAccess(workflowRepository,
            new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC()),
            Validation.buildDefaultValidatorFactory().getValidator(), models);

    @Test
    void theOwnerGetsTheWorkflow() {
        UUID ownerId = UUID.randomUUID();
        Workflow workflow = new Workflow(UUID.randomUUID(), ownerId, "W", false);
        when(workflowRepository.findVisibleTo(workflow.getId(), ownerId)).thenReturn(Optional.of(workflow));

        assertThat(access.requireOwned(Caller.member(ownerId), workflow.getId())).isSameAs(workflow);
    }

    @Test
    void aSharedPublishedWorkflowOfAnotherMemberIsForbidden() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        Workflow workflow = new Workflow(UUID.randomUUID(), ownerId, "W", true);
        when(workflowRepository.findVisibleTo(workflow.getId(), otherId)).thenReturn(Optional.of(workflow));

        assertThatThrownBy(() -> access.requireOwned(Caller.member(otherId), workflow.getId()))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void aPrivateWorkflowOfAnotherMemberIsNotFound() {
        UUID otherId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        when(workflowRepository.findVisibleTo(workflowId, otherId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> access.requireOwned(Caller.member(otherId), workflowId))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void aDeletedOrAbsentWorkflowIsNotFound() {
        UUID ownerId = UUID.randomUUID();
        Workflow deleted = new Workflow(UUID.randomUUID(), ownerId, "W", false);
        deleted.markDeleted();
        when(workflowRepository.findVisibleTo(deleted.getId(), ownerId)).thenReturn(Optional.empty());
        when(workflowRepository.findById(deleted.getId())).thenReturn(Optional.of(deleted));

        assertThatThrownBy(() -> access.requireOwned(Caller.member(ownerId), deleted.getId()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> access.requireOwned(Caller.admin(ownerId), deleted.getId()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> access.requireOwned(Caller.member(ownerId), UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void theProductVideoWorkflowCanBeReadByItsOwner() {
        UUID ownerId = UUID.randomUUID();
        Workflow productVideo = new Workflow(ProductVideoWorkflow.ID, ownerId, "Product Video", true);
        when(workflowRepository.findVisibleTo(ProductVideoWorkflow.ID, ownerId)).thenReturn(Optional.of(productVideo));

        assertThat(access.requireOwned(Caller.member(ownerId), ProductVideoWorkflow.ID)).isSameAs(productVideo);
    }

    private static ModelOption row(String key) {
        return new ModelOption(key, "fal", null, null, null);
    }

    private static StepPins.PinnedWrite write(int index, String type, String stored, String sent) {
        return new StepPins.PinnedWrite(index, type, stored, sent);
    }

    private static Map<String, String> faultsOf(ConstraintViolationException e) {
        Map<String, String> faults = new LinkedHashMap<>();
        e.getConstraintViolations().forEach(violation -> faults.put(violation.getPropertyPath().toString(),
                violation.getMessage()));
        return faults;
    }

    @Test
    void requirePinsJudgesAChangedPin() {
        when(models.runnable(any())).thenReturn(Map.of("generate_video", List.of(row("seedance-1-pro"))));

        pinning.requirePins(List.of(write(0, "generate_video", null, "{\"model\":\"seedance-1-pro\"}")));
        assertThatThrownBy(() -> pinning.requirePins(List.of(write(0, "generate_video", null, "{\"model\":\"veo-3\"}"))))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(faultsOf(e).values())
                                .containsExactly("model: MODEL_NOT_RUNNABLE (seedance-1-pro)"));
    }

    @Test
    void requirePinsSkipsAKeptPin() {
        pinning.requirePins(List.of(write(0, "generate_video", "{\"model\":\"veo-3\"}",
                "{\"model\":\"veo-3\",\"prompt\":\"a\"}")));

        verifyNoInteractions(models);
    }

    @Test
    void requirePinsReadsModelsOncePerDistinctType() {
        when(models.runnable(any())).thenReturn(Map.of("generate_video", List.of(row("a")), "tts", List.of(row("b"))));

        pinning.requirePins(List.of(write(0, "generate_video", null, "{\"model\":\"a\"}"),
                write(1, "tts", null, "{\"model\":\"b\"}"), write(2, "generate_video", null, "{\"model\":\"a\"}")));

        verify(models, times(1)).runnable(Set.of("generate_video", "tts"));
    }

    @Test
    void requirePinsReadsNothingWhenNoConfigHoldsAPin() {
        pinning.requirePins(List.of(write(0, "echo", null, "{\"text\":\"a\"}"), write(1, "echo", null, null)));

        verifyNoInteractions(models);
    }

    @Test
    void theThreeArgumentConstructorJudgesNothing() {
        // Writes without a changed pin pass whatever the port; with no models a pin has nothing to match.
        access.requirePins(List.of(write(0, "echo", null, "{\"text\":\"a\"}"),
                write(1, "generate_video", "{\"model\":\"a\"}", "{\"model\":\"a\"}")));
        assertThatThrownBy(() -> access.requirePins(List.of(write(0, "generate_video", null, "{\"model\":\"a\"}"))))
                .isInstanceOfSatisfying(ConstraintViolationException.class,
                        e -> assertThat(faultsOf(e).values()).containsExactly("model: NO_RUNNABLE_MODELS"));
    }

    @Test
    void requirePinsReportsEveryFaultAtItsStepIndex() {
        when(models.runnable(any())).thenReturn(Map.of("generate_video", List.of(row("a"))));

        assertThatThrownBy(() -> pinning.requirePins(List.of(write(1, "generate_video", null, "{\"model\":\"x\"}"),
                write(3, "generate_video", null, "{\"model\":\"a\"}"),
                write(4, "echo", null, "{\"tier\":\"standard\"}"))))
                .isInstanceOfSatisfying(ConstraintViolationException.class, e -> {
                    Map<String, String> faults = faultsOf(e);
                    assertThat(faults).hasSize(2);
                    assertThat(faults).containsEntry("steps[1].config", "model: MODEL_NOT_RUNNABLE (a)")
                            .containsEntry("steps[4].config", "tier: NO_RUNNABLE_MODELS");
                });
    }
}
