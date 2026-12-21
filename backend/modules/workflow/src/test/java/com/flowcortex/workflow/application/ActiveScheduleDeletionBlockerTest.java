package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.WorkflowSchedule;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActiveScheduleDeletionBlockerTest {

    @Test
    void exposesMetadataAndChecksActiveSchedules() {
        WorkflowScheduleRepository schedules = mock(WorkflowScheduleRepository.class);
        ActiveScheduleDeletionBlocker blocker = new ActiveScheduleDeletionBlocker(schedules);
        UUID userId = UUID.randomUUID();

        assertThat(blocker.key()).isEqualTo("workflow.active_schedule");
        assertThat(blocker.defaultSortOrder()).isEqualTo(3);
        assertThat(blocker.defaultMessageVi()).isNotBlank();
        assertThat(blocker.defaultMessageEn()).isNotBlank();

        when(schedules.existsByOwnerIdAndStatus(userId, WorkflowSchedule.ACTIVE)).thenReturn(true);
        assertThat(blocker.blocks(userId)).isTrue();

        when(schedules.existsByOwnerIdAndStatus(userId, WorkflowSchedule.ACTIVE)).thenReturn(false);
        assertThat(blocker.blocks(userId)).isFalse();
    }
}
