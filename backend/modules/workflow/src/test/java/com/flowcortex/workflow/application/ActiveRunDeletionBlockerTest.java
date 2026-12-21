package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActiveRunDeletionBlockerTest {

    @Test
    void exposesMetadataAndChecksActiveRuns() {
        WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
        ActiveRunDeletionBlocker blocker = new ActiveRunDeletionBlocker(runs);
        UUID userId = UUID.randomUUID();
        Set<RunStatus> active = Set.of(RunStatus.RUNNING, RunStatus.WAITING_APPROVAL, RunStatus.CANCELLING);

        assertThat(blocker.key()).isEqualTo("workflow.active_run");
        assertThat(blocker.defaultSortOrder()).isZero();
        assertThat(blocker.defaultMessageVi()).isNotBlank();
        assertThat(blocker.defaultMessageEn()).isNotBlank();

        when(runs.existsByOwnerIdAndStatusIn(userId, active)).thenReturn(true);
        assertThat(blocker.blocks(userId)).isTrue();

        when(runs.existsByOwnerIdAndStatusIn(userId, active)).thenReturn(false);
        assertThat(blocker.blocks(userId)).isFalse();
    }
}
