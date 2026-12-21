package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RunInsightsTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");
    private static final String TABLE = "[{\"item\":\"A\",\"qty\":2}]";

    private WorkflowRunRepository runRepository;
    private WorkflowRepository workflowRepository;
    private RunStepRepository stepRepository;
    private GeminiRunInsightWriter writer;
    private RunUpdates runUpdates;
    private SimpleMeterRegistry meters;
    private RunInsights insights;

    @BeforeEach
    void setUp() {
        runRepository = mock(WorkflowRunRepository.class);
        workflowRepository = mock(WorkflowRepository.class);
        stepRepository = mock(RunStepRepository.class);
        writer = mock(GeminiRunInsightWriter.class);
        runUpdates = mock(RunUpdates.class);
        meters = new SimpleMeterRegistry();
        insights = new RunInsights(runRepository, workflowRepository, stepRepository, writer, Runnable::run,
                runUpdates, meters);
    }

    @Test
    void skipsWhenRunMissingDeletedChildHasInsightNotOptedInOrNoTable() {
        UUID runId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();

        when(runRepository.findById(runId)).thenReturn(Optional.empty());
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        WorkflowRun deleted = mock(WorkflowRun.class);
        when(deleted.getDeletedAt()).thenReturn(NOW);
        when(runRepository.findById(runId)).thenReturn(Optional.of(deleted));
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        WorkflowRun child = mock(WorkflowRun.class);
        when(child.getParentRunId()).thenReturn(UUID.randomUUID());
        when(runRepository.findById(runId)).thenReturn(Optional.of(child));
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        WorkflowRun alreadyHas = mock(WorkflowRun.class);
        when(alreadyHas.getInsight()).thenReturn("{\"headline\":\"done\"}");
        when(runRepository.findById(runId)).thenReturn(Optional.of(alreadyHas));
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        WorkflowRun plain = new WorkflowRun(runId, wfId, UUID.randomUUID(), "in", NOW);
        when(runRepository.findById(runId)).thenReturn(Optional.of(plain));
        when(workflowRepository.findById(wfId)).thenReturn(Optional.empty());
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        Workflow optIn = new Workflow(wfId, UUID.randomUUID(), "W", false);
        optIn.setGenerateInsight(true);
        when(workflowRepository.findById(wfId)).thenReturn(Optional.of(optIn));
        when(stepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of());
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));

        verifyNoInteractions(writer, runUpdates);
    }

    @Test
    void writesInsightAndCountsWrittenAndSkippedOnRace() {
        UUID runId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        stubEligibleRun(runId, wfId);
        when(writer.answer(anyString())).thenReturn(new LlmJsonResult.Answered(
                "{\"headline\":\"Strong sales\",\"highlights\":[\"Up 20%\"]}", "m", 10, 10));
        when(runRepository.writeInsightIfAbsent(eq(runId), anyString())).thenReturn(1);

        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));
        assertThat(meters.counter(RunInsights.METER, "outcome", "written").count()).isEqualTo(1.0);
        verify(runUpdates).touched(runId);

        when(runRepository.writeInsightIfAbsent(eq(runId), anyString())).thenReturn(0);
        insights.on(new WorkflowRunCompleted(runId, UUID.randomUUID()));
        assertThat(meters.counter(RunInsights.METER, "outcome", "skipped").count()).isEqualTo(1.0);
    }

    private void stubEligibleRun(UUID runId, UUID wfId) {
        WorkflowRun run = new WorkflowRun(runId, wfId, UUID.randomUUID(), "in", NOW);
        Workflow wf = new Workflow(wfId, UUID.randomUUID(), "W", false);
        wf.setGenerateInsight(true);
        RunStep step = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                TABLE, null, NOW, NOW, null, null, null, 0);
        when(runRepository.findById(runId)).thenReturn(Optional.of(run));
        when(workflowRepository.findById(wfId)).thenReturn(Optional.of(wf));
        when(stepRepository.findByRunIdOrderByStepOrderAsc(runId)).thenReturn(List.of(step));
    }
}
