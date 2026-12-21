package com.flowcortex.entity.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.infrastructure.EntityRunStore;
import com.flowcortex.workflow.api.RunRecord;
import com.flowcortex.workflow.api.RunRecords;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityRunCompletionListenerTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");
    private static final Instant FINISHED = Instant.parse("2026-11-20T07:50:00Z");

    private final EntityRunStore store = mock(EntityRunStore.class);
    private final RunRecords runs = mock(RunRecords.class);
    private final EntityRunCompletionListener listener = new EntityRunCompletionListener(store, runs,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void stampsRunFinishedAtWhenPresentOrClockOtherwise() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        RunRecord finished = new RunRecord(runId, ownerId, UUID.randomUUID(), "WF", "completed", null, null, FINISHED,
                List.of());
        when(runs.find(runId)).thenReturn(Optional.of(finished));

        listener.on(new WorkflowRunCompleted(runId, ownerId));
        verify(store).markCompleted(runId, FINISHED);

        UUID missingRun = UUID.randomUUID();
        when(runs.find(missingRun)).thenReturn(Optional.empty());
        listener.on(new WorkflowRunCompleted(missingRun, ownerId));
        verify(store).markCompleted(missingRun, NOW);
    }
}
