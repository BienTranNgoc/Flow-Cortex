package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunViewFactsTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");

    @Test
    void buildsStepEditFactsAndRejectsUnknownStepId() {
        UUID runId = UUID.randomUUID();
        RunStep editable = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                "original", null, NOW, NOW, "edited", NOW, null, 2);
        RunStep pending = new RunStep(UUID.randomUUID(), runId, (short) 2, "echo");

        RunViewFacts facts = RunViewFacts.of(List.of(editable, pending), true);

        assertThat(facts.insightPending()).isTrue();
        RunViewFacts.StepEdit editFact = facts.step(editable.getId());
        assertThat(editFact.editable()).isTrue();
        assertThat(editFact.revision()).isEqualTo(3);
        assertThat(editFact.fields()).hasSize(1);
        assertThat(editFact.fields().getFirst().text()).isEqualTo("edited");

        RunViewFacts.StepEdit pendingFact = facts.step(pending.getId());
        assertThat(pendingFact.editable()).isFalse();
        assertThat(pendingFact.fields()).isEmpty();
        assertThat(pendingFact.revision()).isEqualTo(1);

        assertThatThrownBy(() -> facts.step(UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No edit facts");
    }

    @Test
    void factoryComputesInsightPendingFromWorkflowFlag() {
        WorkflowRepository repo = mock(WorkflowRepository.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        UUID wfId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();

        WorkflowRun run = new WorkflowRun(runId, wfId, UUID.randomUUID(), "in", NOW.minusSeconds(30));
        run.markCompleted(NOW.minusSeconds(10));
        RunStep tableStep = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                "[{\"name\":\"a\",\"score\":1}]", null, NOW, NOW, null, null, null, 0);

        RunViewFactsFactory offFactory = new RunViewFactsFactory(repo, clock, false);
        assertThat(offFactory.of(run, List.of(tableStep)).insightPending()).isFalse();
        verifyNoInteractions(repo);

        Workflow wf = new Workflow(wfId, UUID.randomUUID(), "Table", false);
        wf.setGenerateInsight(true);
        when(repo.findById(wfId)).thenReturn(Optional.of(wf));

        RunViewFactsFactory onFactory = new RunViewFactsFactory(repo, clock, true);
        assertThat(onFactory.of(run, List.of(tableStep)).insightPending()).isTrue();

        when(repo.findById(wfId)).thenReturn(Optional.empty());
        assertThat(onFactory.of(run, List.of(tableStep)).insightPending()).isFalse();
    }
}
