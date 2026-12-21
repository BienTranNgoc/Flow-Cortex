package com.flowcortex.entity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.infrastructure.EntityRunStore;
import com.flowcortex.space.api.PersonalSpaces;
import com.flowcortex.workflow.api.RunRecord;
import com.flowcortex.workflow.api.RunRecords;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class EntityRunUsageImplTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");
    private static final Instant FINISHED = Instant.parse("2026-11-20T07:55:00Z");

    private final RunRecords runs = mock(RunRecords.class);
    private final PersonalSpaces personalSpaces = mock(PersonalSpaces.class);
    private final EntityRunStore store = mock(EntityRunStore.class);
    private final EntityRunUsageImpl usage = new EntityRunUsageImpl(runs, personalSpaces, store,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID runId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID spaceId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();
    private final UUID entityId = UUID.randomUUID();

    private RunRecord run(UUID owner, String status, Instant finishedAt) {
        return new RunRecord(runId, owner, workflowId, "Ad Video", status, null, null, finishedAt, List.of());
    }

    @Test
    void rejectsNullArgumentsAndUnknownOrForeignRun() {
        assertThatThrownBy(() -> usage.record(null, ownerId, List.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> usage.record(runId, null, List.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> usage.record(runId, ownerId, null)).isInstanceOf(NullPointerException.class);

        when(runs.find(runId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> usage.record(runId, ownerId, List.of(entityId)))
                .isInstanceOf(IllegalArgumentException.class);

        when(runs.find(runId)).thenReturn(Optional.of(run(UUID.randomUUID(), "running", null)));
        assertThatThrownBy(() -> usage.record(runId, ownerId, List.of(entityId)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void returnsZeroWhenAllEntityIdsAreEmptyOrNull() {
        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "running", null)));

        assertThat(usage.record(runId, ownerId, Arrays.asList(null, null))).isEqualTo(0);
        verify(store, never()).insertLiveIfAbsent(any(), any(), any(), any(), any(), any());
    }

    @Test
    void completedRunRecordsWithFinishTimeOrClockFallback() {
        when(personalSpaces.personalSpaceOf(ownerId)).thenReturn(spaceId);
        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "completed", FINISHED)));
        when(store.insertLiveIfAbsent(runId, spaceId, List.of(entityId), workflowId, "Ad Video", FINISHED))
                .thenReturn(1);

        assertThat(usage.record(runId, ownerId, List.of(entityId, entityId))).isEqualTo(1);
        verify(store, never()).markCompleted(any(), any());

        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "completed", null)));
        when(store.insertLiveIfAbsent(runId, spaceId, List.of(entityId), workflowId, "Ad Video", NOW)).thenReturn(1);

        assertThat(usage.record(runId, ownerId, List.of(entityId))).isEqualTo(1);
    }

    @Test
    void runningRunWithoutTransactionSynchronizationRechecksImmediately() {
        when(personalSpaces.personalSpaceOf(ownerId)).thenReturn(spaceId);
        when(store.insertLiveIfAbsent(runId, spaceId, List.of(entityId), workflowId, "Ad Video", null)).thenReturn(1);

        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "running", null)))
                .thenReturn(Optional.of(run(ownerId, "running", null)));
        assertThat(usage.record(runId, ownerId, List.of(entityId))).isEqualTo(1);
        verify(store, never()).markCompleted(any(), any());

        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "running", null)))
                .thenReturn(Optional.of(run(ownerId, "completed", FINISHED)));
        assertThat(usage.record(runId, ownerId, List.of(entityId))).isEqualTo(1);
        verify(store).markCompleted(runId, FINISHED);
    }

    @Test
    void runningRunWithActiveTransactionRegistersAfterCommitHook() {
        when(personalSpaces.personalSpaceOf(ownerId)).thenReturn(spaceId);
        when(store.insertLiveIfAbsent(eq(runId), eq(spaceId), eq(List.of(entityId)), eq(workflowId), eq("Ad Video"),
                eq(null))).thenReturn(1);
        when(runs.find(runId)).thenReturn(Optional.of(run(ownerId, "running", null)))
                .thenReturn(Optional.of(run(ownerId, "completed", FINISHED)));

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(usage.record(runId, ownerId, List.of(entityId))).isEqualTo(1);
            verify(store, never()).markCompleted(any(), any());

            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            syncs.getFirst().afterCommit();
            verify(store).markCompleted(runId, FINISHED);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
