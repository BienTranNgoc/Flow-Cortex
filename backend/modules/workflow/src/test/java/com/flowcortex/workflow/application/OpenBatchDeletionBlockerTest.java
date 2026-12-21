package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.infrastructure.BatchRunRepository;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OpenBatchDeletionBlockerTest {

    @Test
    void exposesMetadataAndChecksOpenBatches() {
        BatchRunRepository batches = mock(BatchRunRepository.class);
        OpenBatchDeletionBlocker blocker = new OpenBatchDeletionBlocker(batches);
        UUID userId = UUID.randomUUID();
        Set<String> open = Set.of(BatchStatus.RUNNING.value(), BatchStatus.PAUSED.value());

        assertThat(blocker.key()).isEqualTo("workflow.open_batch");
        assertThat(blocker.defaultSortOrder()).isEqualTo(2);
        assertThat(blocker.defaultMessageVi()).isNotBlank();
        assertThat(blocker.defaultMessageEn()).isNotBlank();

        when(batches.existsByOwnerIdAndStatusIn(userId, open)).thenReturn(true);
        assertThat(blocker.blocks(userId)).isTrue();

        when(batches.existsByOwnerIdAndStatusIn(userId, open)).thenReturn(false);
        assertThat(blocker.blocks(userId)).isFalse();
    }
}
