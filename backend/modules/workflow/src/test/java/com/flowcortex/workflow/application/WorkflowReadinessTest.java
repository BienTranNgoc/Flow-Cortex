package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.WorkflowReadiness;
import com.flowcortex.workflow.api.WorkflowReadiness.Fault;
import com.flowcortex.workflow.api.WorkflowReadiness.Kind;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import jakarta.validation.Validation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link WorkflowReadinessReaderImpl}. */
class WorkflowReadinessTest {

    private static final UUID ANA = UUID.randomUUID();

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowStepRepository stepRepository = mock(WorkflowStepRepository.class);
    private final WorkflowDataEntryRepository dataEntries = mock(WorkflowDataEntryRepository.class);
    private final Workflow workflow = Workflow.draft(UUID.randomUUID(), ANA, "W");

    private WorkflowReadiness read(List<StepExecutor> executors, WorkflowStep... steps) {
        StepExecutorRegistry registry = new StepExecutorRegistry(executors);
        WorkflowWriteAccess writeAccess = new WorkflowWriteAccess(workflowRepository, registry,
                Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                CatalogFixtures.messages());
        when(workflowRepository.findVisibleTo(workflow.getId(), ANA)).thenReturn(Optional.of(workflow));
        when(stepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId())).thenReturn(List.of(steps));
        return new WorkflowReadinessReaderImpl(writeAccess, stepRepository, registry, new WorkflowReadinessGuard(),
                dataEntries)
                .readinessOf(ANA, workflow.getId());
    }

    private WorkflowStep step(int order, String type, String inputRef) {
        return new WorkflowStep(UUID.randomUUID(), workflow.getId(), (short) order, "s" + order, type, inputRef);
    }

    private static StepExecutor switchedOff(String type) {
        StepExecutor executor = mock(StepExecutor.class);
        when(executor.type()).thenReturn(type);
        when(executor.available()).thenReturn(false);
        return executor;
    }

    private static List<StepExecutor> echoAnd(StepExecutor... others) {
        List<StepExecutor> executors = new ArrayList<>(List.of(new EchoStepExecutor()));
        executors.addAll(List.of(others));
        return executors;
    }

    @Test
    void anEmptyDraftHasOneFaultForTheWholeWorkflow() {
        WorkflowReadiness readiness = read(echoAnd());

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.faults()).singleElement().satisfies(fault -> {
            assertThat(fault.stepOrder()).isZero();
            assertThat(fault.stepId()).isNull();
            assertThat(fault.kind()).isEqualTo(Kind.INCOMPLETE);
            assertThat(fault.message().code()).isEqualTo("workflow.incomplete.noSteps");
        });
    }

    @Test
    void twoValidEchoStepsAreReady() {
        WorkflowReadiness readiness = read(echoAnd(), step(1, "echo", null), step(2, "echo", "{step:1}"));

        assertThat(readiness.ready()).isTrue();
        assertThat(readiness.faults()).isEmpty();
        assertThat(readiness.unavailableTypes()).isEmpty();
    }

    @Test
    void aStepReadingAnUnknownDataKeyIsWarnedAboutAndTheWorkflowStaysReady() {
        when(dataEntries.findKeys(workflow.getId())).thenReturn(Set.of("brand"));
        WorkflowStep unknown = step(2, "echo", "{data:tone}");

        WorkflowReadiness readiness = read(echoAnd(), step(1, "echo", "{data:brand}"), unknown);

        assertThat(readiness.ready()).isTrue();
        assertThat(readiness.warnings()).singleElement().satisfies(warning -> {
            assertThat(warning.stepId()).isEqualTo(unknown.getId());
            assertThat(warning.message().code()).isEqualTo("workflow.readiness.dataKeyUnknown");
            assertThat(warning.message().args()).containsExactly("tone");
        });
    }

    @Test
    void aStepReadingALaterStepIsIncompleteWithTheRunStartReason() {
        WorkflowStep first = step(1, "echo", "{step:2}");

        WorkflowReadiness readiness = read(echoAnd(), first, step(2, "echo", null));

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.faults()).singleElement().satisfies(fault -> {
            assertThat(fault.stepOrder()).isEqualTo(1);
            assertThat(fault.stepId()).isEqualTo(first.getId());
            assertThat(fault.kind()).isEqualTo(Kind.INCOMPLETE);
            assertThat(fault.message().code()).isEqualTo("workflow.incomplete.notEarlierStep");
        });
    }

    @Test
    void aStepOfASwitchedOffTypeIsUnavailableAndTheTypeIsListed() {
        WorkflowReadiness readiness = read(echoAnd(switchedOff("drive.read")), step(1, "echo", null),
                step(2, "drive.read", null));

        assertThat(readiness.ready()).isFalse();
        assertThat(readiness.faults()).extracting(Fault::stepOrder, Fault::kind)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(2, Kind.UNAVAILABLE));
        assertThat(readiness.unavailableTypes()).containsExactly("drive.read");
    }

    @Test
    void typesSwitchedOffAreListedEvenWhenTheDraftDoesNotUseThemAndItStaysReady() {
        WorkflowReadiness readiness = read(echoAnd(switchedOff("tts"), switchedOff("translate")),
                step(1, "echo", null));

        assertThat(readiness.ready()).isTrue();
        assertThat(readiness.faults()).isEmpty();
        assertThat(readiness.unavailableTypes()).containsExactly("translate", "tts");
    }
}
