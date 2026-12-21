package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.CompletedRuns.CompletedRunRef;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CompletedRunsImplTest {

    @Test
    void checksCompletedRunExistenceAndEarliestRef() {
        WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
        CompletedRunsImpl service = new CompletedRunsImpl(runs);
        UUID ownerId = UUID.randomUUID();

        when(runs.existsByOwnerIdAndStatus(ownerId, RunStatus.COMPLETED)).thenReturn(true);
        assertThat(service.hasCompletedRun(ownerId)).isTrue();

        when(runs.findFirstByOwnerIdAndStatusOrderByStartedAtAscIdAsc(ownerId, RunStatus.COMPLETED))
                .thenReturn(Optional.empty());
        assertThat(service.earliestCompletedRun(ownerId)).isEmpty();

        UUID runId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant finished = Instant.parse("2026-12-20T10:00:00Z");
        WorkflowRun run = mock(WorkflowRun.class);
        when(run.getId()).thenReturn(runId);
        when(run.getWorkflowId()).thenReturn(wfId);
        when(run.getFinishedAt()).thenReturn(finished);
        when(runs.findFirstByOwnerIdAndStatusOrderByStartedAtAscIdAsc(ownerId, RunStatus.COMPLETED))
                .thenReturn(Optional.of(run));

        assertThat(service.earliestCompletedRun(ownerId))
                .contains(new CompletedRunRef(runId, wfId, finished));
    }
}
