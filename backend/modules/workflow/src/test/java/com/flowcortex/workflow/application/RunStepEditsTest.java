package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunStepOutputEdited;
import com.flowcortex.workflow.api.StepEditView;
import com.flowcortex.workflow.application.RunStepEdits.FieldEdit;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.RunStepOutputVersion;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepOutputVersionRepository;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;

class RunStepEditsTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");

    private WorkflowRunRepository runRepository;
    private RunStepRepository stepRepository;
    private RunStepOutputVersionRepository versionRepository;
    private RunUpdates runUpdates;
    private ApplicationEventPublisher events;
    private RunStepEdits edits;

    private UUID caller;
    private UUID runId;
    private UUID stepId;
    private WorkflowRun run;

    @BeforeEach
    void setUp() {
        runRepository = mock(WorkflowRunRepository.class);
        stepRepository = mock(RunStepRepository.class);
        versionRepository = mock(RunStepOutputVersionRepository.class);
        runUpdates = mock(RunUpdates.class);
        events = mock(ApplicationEventPublisher.class);
        edits = new RunStepEdits(runRepository, stepRepository, versionRepository, runUpdates, events,
                Clock.fixed(NOW, ZoneOffset.UTC));

        caller = UUID.randomUUID();
        runId = UUID.randomUUID();
        stepId = UUID.randomUUID();
        run = new WorkflowRun(runId, UUID.randomUUID(), caller, "input", NOW);
        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.of(run));
    }

    @Test
    void theOutputOfAFilmStepCannotBeEditedUndoneOrDiscarded() {
        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.of(
                new com.flowcortex.workflow.domain.WorkflowRun(runId,
                        com.flowcortex.workflow.api.FilmWorkflow.ID, caller, "in", NOW)));

        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable action
                : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                        () -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 0),
                        () -> edits.undo(caller, runId, stepId),
                        () -> edits.discard(caller, runId, stepId))) {
            assertThatThrownBy(action).isInstanceOf(com.flowcortex.shared.web.LocalizedStatusException.class);
        }

        verify(stepRepository, never()).findByIdAndRunIdForUpdate(any(), any());
    }

    @Test
    void editAppliesFirstChangeStoresVersionAndPublishesEvent() {
        RunStep step = completedStep("echo", "Hello world", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(step));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of());
        when(stepRepository.applyEdit(eq(stepId), eq(0), eq("Hello team"), eq(NOW), any())).thenReturn(1);

        StepEditView view = edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "Hello team")), 1);

        assertThat(view.runId()).isEqualTo(runId);
        assertThat(view.stepId()).isEqualTo(stepId);
        assertThat(view.editedOutput()).isEqualTo("Hello team");
        assertThat(view.editedAt()).isEqualTo(NOW);
        assertThat(view.revision()).isEqualTo(2);
        assertThat(view.fields()).hasSize(1);
        assertThat(view.fields().getFirst().text()).isEqualTo("Hello team");

        ArgumentCaptor<RunStepOutputVersion> saved = ArgumentCaptor.forClass(RunStepOutputVersion.class);
        verify(versionRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getVersion()).isEqualTo(1);
        assertThat(saved.getValue().getContent()).contains("Hello team");
        verify(versionRepository).deleteOldestBeyond(stepId, StepEditRules.MAX_VERSIONS);
        verify(runUpdates).touched(runId);
        verify(events).publishEvent(new RunStepOutputEdited(runId, caller));
    }

    @Test
    void editOnAlreadyEditedStepReadsCurrentVersionAndIncrementsVersionNumber() {
        String original = "{\"segments\":[{\"index\":0,\"zh\":\"a\",\"vi\":\"one\"},{\"index\":1,\"zh\":\"b\",\"vi\":\"two\"}]}";
        String edited = "{\"segments\":[{\"index\":0,\"zh\":\"a\",\"vi\":\"ONE\"},{\"index\":1,\"zh\":\"b\",\"vi\":\"two\"}]}";
        RunStep step = completedStep("translate", original, edited, 1);
        RunStepOutputVersion latest = new RunStepOutputVersion(UUID.randomUUID(), stepId, 3,
                "{\"/segments/0/vi\":\"ONE\",\"/segments/1/vi\":\"two\"}", NOW.minusSeconds(10));
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(step));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of(latest));
        when(stepRepository.applyEdit(eq(stepId), eq(1), any(), eq(NOW), any())).thenReturn(1);

        StepEditView view = edits.edit(caller, runId, stepId, List.of(new FieldEdit("/segments/1/vi", "TWO")), 2);

        assertThat(view.revision()).isEqualTo(3);
        assertThat(view.editedOutput()).contains("\"ONE\"").contains("\"TWO\"");
        ArgumentCaptor<RunStepOutputVersion> saved = ArgumentCaptor.forClass(RunStepOutputVersion.class);
        verify(versionRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getVersion()).isEqualTo(4);
    }

    @Test
    void editFailsNotFoundWhenRunOrStepIsMissing() {
        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 1))
                .isInstanceOf(NotFoundException.class);

        when(runRepository.findByIdAndOwnerId(runId, caller)).thenReturn(Optional.of(run));
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 1))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void editRefusesInvalidRevision() {
        RunStep step = completedStep("echo", "Hello", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(step));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), null))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> {
                    StepEditRequestException req = (StepEditRequestException) ex;
                    assertThat(req.field()).isEqualTo("expectedRevision");
                    assertThat(req.detail().code()).isEqualTo("workflow.runStep.fieldsInvalid");
                });

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 0))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).field()).isEqualTo("expectedRevision"));
    }

    @Test
    void editRefusesNonEditableStepAndRevisionConflict() {
        RunStep pending = new RunStep(stepId, runId, (short) 1, "echo");
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(pending));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 1))
                .isInstanceOf(StepEditRefusedException.class)
                .satisfies(ex -> {
                    StepEditRefusedException refused = (StepEditRefusedException) ex;
                    assertThat(refused.code()).isEqualTo(StepEditRules.NOT_EDITABLE);
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(refused.getBody().getProperties()).containsEntry("code", StepEditRules.NOT_EDITABLE);
                });

        RunStep editable = completedStep("echo", "Hello", null, 2);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(editable));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "x")), 1))
                .isInstanceOf(StepEditRefusedException.class)
                .satisfies(ex -> assertThat(((StepEditRefusedException) ex).code())
                        .isEqualTo(StepEditRules.REVISION_CONFLICT));
    }

    @Test
    void editMapsAllFieldRefusalReasonsToRequestException() {
        RunStep echoStep = completedStep("echo", "Hello", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(echoStep));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, null, 1))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).detail().code())
                        .isEqualTo("workflow.runStep.fieldsInvalid"));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "   ")), 1))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).detail().code())
                        .isEqualTo("workflow.runStep.fieldBlank"));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("/bad", "ok")), 1))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).detail().code())
                        .isEqualTo("workflow.runStep.fieldNotEditable"));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "{\"a\":1}")), 1))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).detail().code())
                        .isEqualTo("workflow.runStep.fieldsInvalid"));

        RunStep scriptStep = completedStep("generate_script", "{\"script\":\"hi\"}", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(scriptStep));
        assertThatThrownBy(() -> edits.edit(caller, runId, stepId,
                List.of(new FieldEdit("/script", "a".repeat(8001))), 1))
                .isInstanceOf(StepEditRequestException.class)
                .satisfies(ex -> assertThat(((StepEditRequestException) ex).detail().code())
                        .isEqualTo("workflow.runStep.fieldTooLong"));
    }

    @Test
    void editThrowsIllegalStateWhenCurrentEditHasNoVersionOrCorruptJson() {
        RunStep step = completedStep("echo", "Hello", "Edited", 1);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(step));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of());

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "New")), 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no stored version");

        RunStepOutputVersion corrupt = new RunStepOutputVersion(UUID.randomUUID(), stepId, 1, "{broken", NOW);
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of(corrupt));

        assertThatThrownBy(() -> edits.edit(caller, runId, stepId, List.of(new FieldEdit("", "New")), 2))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("holds no field values");
    }

    @Test
    void undoRefusesWhenNoEditClearsWhenOneVersionAndRestoresWhenTwo() {
        RunStep unedited = completedStep("echo", "Hello", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(unedited));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of());

        assertThatThrownBy(() -> edits.undo(caller, runId, stepId))
                .isInstanceOf(StepEditRefusedException.class)
                .satisfies(ex -> assertThat(((StepEditRefusedException) ex).code())
                        .isEqualTo(StepEditRules.NOTHING_TO_UNDO));

        RunStep oneVersion = completedStep("echo", "Hello", "First", 1);
        RunStepOutputVersion v1 = new RunStepOutputVersion(UUID.randomUUID(), stepId, 1, "{\"\":\"First\"}", NOW);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(oneVersion));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of(v1));
        when(stepRepository.applyEdit(eq(stepId), eq(1), isNull(), isNull(), isNull())).thenReturn(1);

        StepEditView cleared = edits.undo(caller, runId, stepId);
        assertThat(cleared.editedOutput()).isNull();
        assertThat(cleared.revision()).isEqualTo(3);

        RunStep twoVersions = completedStep("echo", "Hello", "Second", 2);
        RunStepOutputVersion v2 = new RunStepOutputVersion(UUID.randomUUID(), stepId, 2, "{\"\":\"Second\"}", NOW);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(twoVersions));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of(v2, v1));
        when(stepRepository.applyEdit(eq(stepId), eq(2), eq("First"), eq(NOW), any())).thenReturn(1);

        StepEditView restored = edits.undo(caller, runId, stepId);
        assertThat(restored.editedOutput()).isEqualTo("First");
        assertThat(restored.revision()).isEqualTo(4);
    }

    @Test
    void undoThrowsIllegalStateWhenStoredVersionNoLongerApplies() {
        RunStep step = completedStep("echo", "Hello", "Second", 2);
        RunStepOutputVersion v2 = new RunStepOutputVersion(UUID.randomUUID(), stepId, 2, "{\"\":\"Second\"}", NOW);
        RunStepOutputVersion badV1 = new RunStepOutputVersion(UUID.randomUUID(), stepId, 1, "{\"/missing\":\"x\"}", NOW);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(step));
        when(versionRepository.findTop2ByRunStepIdOrderByVersionDesc(stepId)).thenReturn(List.of(v2, badV1));

        assertThatThrownBy(() -> edits.undo(caller, runId, stepId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no longer applies");
    }

    @Test
    void discardIsNoOpWithoutEditAndClearsWhenEdited() {
        RunStep unedited = completedStep("echo", "Hello", null, 0);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(unedited));

        StepEditView untouched = edits.discard(caller, runId, stepId);
        assertThat(untouched.editedOutput()).isNull();
        assertThat(untouched.revision()).isEqualTo(1);
        verify(stepRepository, never()).applyEdit(any(), eq(0), any(), any(), any());
        verify(runUpdates, never()).touched(any());

        RunStep edited = completedStep("echo", "Hello", "Changed", 1);
        when(stepRepository.findByIdAndRunIdForUpdate(stepId, runId)).thenReturn(Optional.of(edited));
        when(stepRepository.applyEdit(eq(stepId), eq(1), isNull(), isNull(), isNull())).thenReturn(1);

        StepEditView discarded = edits.discard(caller, runId, stepId);
        assertThat(discarded.editedOutput()).isNull();
        assertThat(discarded.revision()).isEqualTo(3);
        verify(runUpdates).touched(runId);
        verify(events).publishEvent(new RunStepOutputEdited(runId, caller));
    }

    private RunStep completedStep(String type, String output, String editedOutput, int editSeq) {
        return RunStep.reused(stepId, runId, (short) 1, type, "in", null, null, output, null,
                NOW.minusSeconds(60), NOW.minusSeconds(30), editedOutput,
                editedOutput == null ? null : NOW.minusSeconds(10),
                editedOutput == null ? null : BigDecimal.TEN, editSeq);
    }
}
