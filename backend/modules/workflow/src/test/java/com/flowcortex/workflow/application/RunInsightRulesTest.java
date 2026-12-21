package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class RunInsightRulesTest {

    private static final Instant NOW = Instant.parse("2026-08-10T10:00:00Z");
    private static final String TABLE = "[{\"col\":\"v\"}]";

    @Test
    void resultTableUsesHighestOrderStepEffectiveOutput() {
        UUID runId = UUID.randomUUID();
        RunStep first = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                TABLE, null, NOW, NOW, null, null, null, 0);
        RunStep second = RunStep.reused(UUID.randomUUID(), runId, (short) 2, "echo", "in", null, null,
                "plain text", null, NOW, NOW, TABLE, NOW, null, 1);

        assertThat(RunInsightRules.resultTable(List.of())).isEmpty();
        assertThat(RunInsightRules.resultTable(List.of(first, second))).isPresent();
    }

    @Test
    void pendingEvaluatesEveryPreconditionAndShortCircuitsOptedIn() {
        UUID runId = UUID.randomUUID();
        RunStep tableStep = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                TABLE, null, NOW, NOW, null, null, null, 0);
        RunStep textStep = RunStep.reused(UUID.randomUUID(), runId, (short) 1, "echo", "in", null, null,
                "not a table", null, NOW, NOW, null, null, null, 0);

        WorkflowRun completed = mockRun(RunStatus.COMPLETED, null, null, NOW.minusSeconds(30));
        assertThat(RunInsightRules.pending(true, completed, List.of(tableStep), NOW, () -> true)).isTrue();
        assertThat(RunInsightRules.pending(true, completed, List.of(tableStep), NOW, () -> false)).isFalse();

        AtomicBoolean queried = new AtomicBoolean(false);
        assertThat(RunInsightRules.pending(false, completed, List.of(tableStep), NOW, () -> {
            queried.set(true);
            return true;
        })).isFalse();
        assertThat(queried.get()).isFalse();

        assertThat(RunInsightRules.pending(true, mockRun(RunStatus.RUNNING, null, null, NOW),
                List.of(tableStep), NOW, () -> true)).isFalse();
        assertThat(RunInsightRules.pending(true, mockRun(RunStatus.COMPLETED, UUID.randomUUID(), null, NOW),
                List.of(tableStep), NOW, () -> true)).isFalse();
        assertThat(RunInsightRules.pending(true, mockRun(RunStatus.COMPLETED, null, "{\"headline\":\"x\"}", NOW),
                List.of(tableStep), NOW, () -> true)).isFalse();
        assertThat(RunInsightRules.pending(true, mockRun(RunStatus.COMPLETED, null, null, null),
                List.of(tableStep), NOW, () -> true)).isFalse();
        assertThat(RunInsightRules.pending(true,
                mockRun(RunStatus.COMPLETED, null, null, NOW.minus(RunInsightRules.PENDING_WINDOW)),
                List.of(tableStep), NOW, () -> true)).isFalse();
        assertThat(RunInsightRules.pending(true, completed, List.of(textStep), NOW, () -> true)).isFalse();
    }

    private static WorkflowRun mockRun(RunStatus status, UUID parentRunId, String insight, Instant finishedAt) {
        WorkflowRun run = mock(WorkflowRun.class);
        when(run.getStatus()).thenReturn(status);
        when(run.getParentRunId()).thenReturn(parentRunId);
        when(run.getInsight()).thenReturn(insight);
        when(run.getFinishedAt()).thenReturn(finishedAt);
        return run;
    }
}
