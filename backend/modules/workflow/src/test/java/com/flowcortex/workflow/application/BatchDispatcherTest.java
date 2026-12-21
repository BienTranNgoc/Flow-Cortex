package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowRunService;
import com.flowcortex.workflow.application.BatchDispatchConfig.BatchDispatchExecutor;
import com.flowcortex.workflow.domain.BatchRun;
import com.flowcortex.workflow.domain.BatchRunRow;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.BatchRowCounts;
import com.flowcortex.workflow.infrastructure.BatchRunRepository;
import com.flowcortex.workflow.infrastructure.BatchRunRowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

class BatchDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-12-20T12:00:00Z");
    private static final Duration LEASE = Duration.ofMinutes(2);

    private BatchRunRepository batches;
    private BatchRunRowRepository rows;
    private WorkflowRunRepository runs;
    private WorkflowRunService runService;
    private RunCancellation cancellation;
    private RunStartPreflight preflight;
    private UserDirectory users;
    private ThreadPoolTaskExecutor pool;
    private BatchDispatcher dispatcher;

    private final UUID batchId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        batches = mock(BatchRunRepository.class);
        rows = mock(BatchRunRowRepository.class);
        runs = mock(WorkflowRunRepository.class);
        runService = mock(WorkflowRunService.class);
        cancellation = mock(RunCancellation.class);
        preflight = mock(RunStartPreflight.class);
        users = mock(UserDirectory.class);
        pool = mock(ThreadPoolTaskExecutor.class);
        dispatcher = newDispatcher(true);
    }

    private BatchDispatcher newDispatcher(boolean enabled) {
        return new BatchDispatcher(batches, rows, runs, runService, cancellation, preflight, users,
                new BatchDispatchExecutor(pool), Clock.fixed(NOW, ZoneOffset.UTC), enabled, LEASE, 5, 8);
    }

    private BatchRun batch(String status, String pauseReason, Instant finishedAt) {
        BatchRun b = new BatchRun(batchId, ownerId, workflowId, null, "B", (short) 2, true, 2, NOW);
        ReflectionTestUtils.setField(b, "status", status);
        ReflectionTestUtils.setField(b, "pauseReason", pauseReason);
        ReflectionTestUtils.setField(b, "finishedAt", finishedAt);
        return b;
    }

    private BatchRunRow row(int index, String input, UUID runId, short startFailures) {
        BatchRunRow r = new BatchRunRow(UUID.randomUUID(), batchId, index, null, input);
        ReflectionTestUtils.setField(r, "runId", runId);
        ReflectionTestUtils.setField(r, "startFailures", startFailures);
        return r;
    }

    private void grantLease() {
        when(batches.takeLease(eq(batchId), any(), eq(NOW), eq(NOW.plus(LEASE)))).thenReturn(1);
        when(batches.holdsLease(eq(batchId), any())).thenReturn(true);
    }

    @Test
    void requestRespectsEnabledFlagDeduplicationAndTaskRejection() {
        BatchDispatcher disabled = newDispatcher(false);
        disabled.on(new BatchDispatchRequested(batchId));
        verify(pool, never()).execute(any());

        List<Runnable> tasks = new ArrayList<>();
        doAnswer(inv -> {
            tasks.add(inv.getArgument(0));
            return null;
        }).when(pool).execute(any());

        dispatcher.on(new BatchDispatchRequested(batchId));
        dispatcher.request(batchId);
        assertThat(tasks).hasSize(1);

        when(batches.takeLease(eq(batchId), any(), any(), any())).thenReturn(0);
        tasks.getFirst().run();

        doThrow(new TaskRejectedException("full")).when(pool).execute(any());
        dispatcher.request(batchId);

        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(pool).execute(any());
        dispatcher.request(batchId);
        verify(batches, times(2)).takeLease(eq(batchId), any(), any(), any());
    }

    @Test
    void dispatchHandlesFinishedBatchMissingBatchAndReleaseFailure() {
        grantLease();
        when(batches.findById(batchId)).thenReturn(Optional.of(batch(BatchRun.COMPLETED, null, NOW)));
        doThrow(new RuntimeException("db down")).when(batches).releaseLease(eq(batchId), any());

        dispatcher.dispatch(batchId);
        verify(batches).releaseLease(eq(batchId), any());

        when(batches.findById(batchId)).thenReturn(Optional.empty());
        dispatcher.dispatch(batchId);
    }

    @Test
    void dispatchCancelsWhenOwnerMissingOrSuspendedAndResolvesAbandonedClaims() {
        grantLease();
        BatchRun running = batch(BatchRun.RUNNING, null, null);
        BatchRun cancelled = batch(BatchRun.CANCELLED, null, null);
        when(batches.findById(batchId)).thenReturn(Optional.of(running), Optional.of(cancelled));
        when(users.findById(ownerId)).thenReturn(Optional.empty());
        when(batches.cancelUnderLease(eq(batchId), any(), eq(BatchStatus.CANCEL_OWNER_INACTIVE))).thenReturn(1);

        BatchRunRow withRun = row(0, "a", null, (short) 0);
        BatchRunRow withoutRun = row(1, "b", null, (short) 0);
        when(rows.findAbandonedStarting(batchId, NOW.minus(LEASE.multipliedBy(2))))
                .thenReturn(List.of(withRun, withoutRun));
        WorkflowRun existingRun = mock(WorkflowRun.class);
        UUID runId = UUID.randomUUID();
        when(existingRun.getId()).thenReturn(runId);
        when(runs.findByOwnerIdAndRequestKey(ownerId, "batch:" + batchId + ":0"))
                .thenReturn(Optional.of(existingRun));
        when(runs.findByOwnerIdAndRequestKey(ownerId, "batch:" + batchId + ":1"))
                .thenReturn(Optional.empty());
        when(rows.backToPending(eq(withoutRun.getId()), any(), eq(false), eq(NOW))).thenReturn(1);
        when(rows.findLiveNotStopRequested(batchId)).thenReturn(List.of());
        when(batches.finishCancelled(eq(batchId), eq(NOW), any())).thenReturn(1);

        dispatcher.dispatch(batchId);

        verify(rows).markRunning(withRun.getId(), runId, NOW);
        verify(rows).backToPending(eq(withoutRun.getId()), any(), eq(false), eq(NOW));
        verify(batches).finishCancelled(eq(batchId), eq(NOW), any());

        when(batches.findById(batchId)).thenReturn(Optional.of(batch(BatchRun.PAUSED, BatchStatus.PAUSE_MEMBER, null)),
                Optional.of(cancelled));
        when(users.findById(ownerId)).thenThrow(new AccessDeniedException("suspended"));
        when(rows.findAbandonedStarting(any(), any())).thenReturn(List.of());
        dispatcher.dispatch(batchId);
        verify(batches, times(2)).cancelUnderLease(eq(batchId), any(), eq(BatchStatus.CANCEL_OWNER_INACTIVE));
    }

    @Test
    void dispatchUnavailablePauseChecksRecoveryOutcomes() {
        grantLease();
        when(users.findById(ownerId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(rows.findAbandonedStarting(any(), any())).thenReturn(List.of());

        BatchRun pausedUnavail = batch(BatchRun.PAUSED, BatchStatus.PAUSE_UNAVAILABLE, null);
        BatchRun running = batch(BatchRun.RUNNING, null, null);
        Workflow wf = mock(Workflow.class);
        when(preflight.resolve(ownerId, workflowId)).thenReturn(wf);
        when(batches.findById(batchId)).thenReturn(Optional.of(pausedUnavail), Optional.of(running),
                Optional.of(running));
        when(batches.resumeUnavailable(eq(batchId), any())).thenReturn(1);
        when(rows.claimNext(eq(batchId), any(), eq(NOW), eq(5), eq(8), eq(BatchDispatcher.PASS_BUDGET)))
                .thenReturn(List.of());
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of(new BatchRowCounts(batchId, 1, 0, 0, 0, 0)));

        dispatcher.dispatch(batchId);
        verify(batches).resumeUnavailable(eq(batchId), any());

        when(batches.findById(batchId)).thenReturn(Optional.of(pausedUnavail));
        doThrow(new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("down")))
                .when(preflight).resolve(ownerId, workflowId);
        dispatcher.dispatch(batchId);
        verify(batches, times(1)).resumeUnavailable(eq(batchId), any());

        doThrow(new RuntimeException("boom")).when(preflight).resolve(ownerId, workflowId);
        dispatcher.dispatch(batchId);
        verify(batches, times(1)).resumeUnavailable(eq(batchId), any());

        when(batches.findById(batchId)).thenReturn(Optional.of(pausedUnavail), Optional.of(running),
                Optional.of(running));
        doThrow(new InsufficientCreditsException(10, 5)).when(preflight).resolve(ownerId, workflowId);
        dispatcher.dispatch(batchId);
        verify(batches, times(2)).resumeUnavailable(eq(batchId), any());

        when(batches.findById(batchId)).thenReturn(Optional.of(pausedUnavail), Optional.of(running),
                Optional.of(running));
        doThrow(new NotFoundException(new LocalizedMessage("gone"))).when(preflight).resolve(ownerId, workflowId);
        dispatcher.dispatch(batchId);
        verify(batches, times(3)).resumeUnavailable(eq(batchId), any());
    }

    @Test
    void dispatchStartsRowsAndFinishesWhenCompleteOrWithErrors() {
        grantLease();
        when(users.findById(ownerId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(rows.findAbandonedStarting(any(), any())).thenReturn(List.of());

        BatchRun running = batch(BatchRun.RUNNING, null, null);
        when(batches.findById(batchId)).thenReturn(Optional.of(running));

        BatchRunRow r0 = row(0, "hello", null, (short) 0);
        when(rows.claimNext(eq(batchId), any(), eq(NOW), eq(5), eq(8), eq(BatchDispatcher.PASS_BUDGET)))
                .thenReturn(List.of(r0.getId()));
        when(rows.findByIdInOrderByRowIndex(List.of(r0.getId()))).thenReturn(List.of(r0));
        RunView runView = mock(RunView.class);
        UUID runId = UUID.randomUUID();
        when(runView.id()).thenReturn(runId);
        when(runService.startRun(eq(ownerId), eq(workflowId), eq("hello"), isNull(), isNull(), isNull(),
                eq(true), eq("batch:" + batchId + ":0"))).thenReturn(runView);
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of(new BatchRowCounts(batchId, 0, 0, 1, 0, 0)));
        when(batches.finish(eq(batchId), eq(BatchRun.COMPLETED), eq(NOW), any())).thenReturn(1);

        dispatcher.dispatch(batchId);

        verify(rows).markRunning(r0.getId(), runId, NOW);
        verify(batches).finish(eq(batchId), eq(BatchRun.COMPLETED), eq(NOW), any());

        when(rows.claimNext(eq(batchId), any(), eq(NOW), eq(5), eq(8), eq(BatchDispatcher.PASS_BUDGET)))
                .thenReturn(List.of());
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of(new BatchRowCounts(batchId, 0, 0, 0, 1, 0)));
        when(batches.finish(eq(batchId), eq(BatchRun.COMPLETED_WITH_ERRORS), eq(NOW), any())).thenReturn(1);
        dispatcher.dispatch(batchId);
        verify(batches).finish(eq(batchId), eq(BatchRun.COMPLETED_WITH_ERRORS), eq(NOW), any());

        when(rows.countsFor(List.of(batchId))).thenReturn(List.of(new BatchRowCounts(batchId, 0, 1, 0, 0, 0)));
        dispatcher.dispatch(batchId);
        verify(batches, times(1)).finish(eq(batchId), eq(BatchRun.COMPLETED), eq(NOW), any());

        when(batches.findById(batchId)).thenReturn(Optional.of(batch(BatchRun.COMPLETED, null, null)));
        dispatcher.dispatch(batchId);
    }

    @Test
    void dispatchHandlesAllRefusalOutcomesAndLeaseLoss() {
        grantLease();
        when(users.findById(ownerId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(rows.findAbandonedStarting(any(), any())).thenReturn(List.of());
        BatchRun running = batch(BatchRun.RUNNING, null, null);
        when(batches.findById(batchId)).thenReturn(Optional.of(running));
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of(new BatchRowCounts(batchId, 1, 0, 0, 0, 0)));

        BatchRunRow r0 = row(0, "a", null, (short) 0);
        BatchRunRow r1 = row(1, "b", null, (short) 0);
        when(rows.claimNext(eq(batchId), any(), eq(NOW), eq(5), eq(8), eq(BatchDispatcher.PASS_BUDGET)))
                .thenReturn(List.of(r0.getId(), r1.getId()));
        when(rows.findByIdInOrderByRowIndex(List.of(r0.getId(), r1.getId()))).thenReturn(List.of(r0, r1));
        when(rows.backToPending(any(), any(), anyBoolean(), eq(NOW))).thenReturn(1);

        // PAUSE
        doThrow(new InsufficientCreditsException(5, 1)).when(runService)
                .startRun(eq(ownerId), eq(workflowId), eq("a"), any(), any(), any(), eq(true), anyString());
        when(batches.pauseUnderLease(eq(batchId), any(), eq(BatchStatus.PAUSE_INSUFFICIENT_CREDITS))).thenReturn(1);
        dispatcher.dispatch(batchId);
        verify(batches).pauseUnderLease(eq(batchId), any(), eq(BatchStatus.PAUSE_INSUFFICIENT_CREDITS));

        // CANCEL_BATCH
        doThrow(new NotFoundException(new LocalizedMessage("wf.gone"))).when(runService)
                .startRun(eq(ownerId), eq(workflowId), eq("a"), any(), any(), any(), eq(true), anyString());
        when(batches.cancelUnderLease(eq(batchId), any(), eq(BatchStatus.CANCEL_WORKFLOW_UNAVAILABLE))).thenReturn(1);
        when(runs.findByOwnerIdAndRequestKey(eq(ownerId), anyString())).thenReturn(Optional.empty());
        dispatcher.dispatch(batchId);
        verify(batches).cancelUnderLease(eq(batchId), any(), eq(BatchStatus.CANCEL_WORKFLOW_UNAVAILABLE));

        // FAIL_ROW continues to r1 -> RETRY_ROW stops
        doThrow(new ConflictException(new LocalizedMessage("row.bad"))).when(runService)
                .startRun(eq(ownerId), eq(workflowId), eq("a"), any(), any(), any(), eq(true), anyString());
        doThrow(new RuntimeException("transient")).when(runService)
                .startRun(eq(ownerId), eq(workflowId), eq("b"), any(), any(), any(), eq(true), anyString());
        when(rows.fail(eq(r0.getId()), any(), anyString(), anyString(), eq(NOW))).thenReturn(1);
        dispatcher.dispatch(batchId);
        verify(rows).fail(eq(r0.getId()), any(), anyString(), anyString(), eq(NOW));
        verify(rows).backToPending(eq(r1.getId()), any(), eq(true), eq(NOW));

        // Lease lost on empty claim
        when(rows.claimNext(eq(batchId), any(), eq(NOW), eq(5), eq(8), eq(BatchDispatcher.PASS_BUDGET)))
                .thenReturn(List.of());
        when(batches.holdsLease(eq(batchId), any())).thenReturn(false);
        dispatcher.dispatch(batchId);

        // Lease lost inside applied(0)
        when(rows.syncFromRuns(batchId, NOW)).thenReturn(1);
        when(batches.findById(batchId)).thenReturn(Optional.of(batch(BatchRun.CANCELLED, null, null)));
        when(rows.findLiveNotStopRequested(batchId)).thenReturn(List.of());
        when(batches.finishCancelled(eq(batchId), eq(NOW), any())).thenReturn(0);
        when(batches.holdsLease(eq(batchId), any())).thenReturn(false);
        dispatcher.dispatch(batchId);
    }

    @Test
    void settleCancelledHandlesAllStopOutcomes() {
        grantLease();
        when(rows.findAbandonedStarting(any(), any())).thenReturn(List.of());
        when(batches.findById(batchId)).thenReturn(Optional.of(batch(BatchRun.CANCELLED, null, null)));
        when(batches.finishCancelled(eq(batchId), eq(NOW), any())).thenReturn(0);

        UUID runOk = UUID.randomUUID();
        UUID runConflict = UUID.randomUUID();
        UUID runNotFound = UUID.randomUUID();
        UUID run503 = UUID.randomUUID();
        UUID run400 = UUID.randomUUID();
        UUID runErr = UUID.randomUUID();

        BatchRunRow r0 = row(0, "0", runOk, (short) 0);
        BatchRunRow r1 = row(1, "1", runConflict, (short) 0);
        BatchRunRow r2 = row(2, "2", runNotFound, (short) 0);
        BatchRunRow r3 = row(3, "3", run503, (short) 0);
        BatchRunRow r4 = row(4, "4", run400, (short) 0);
        BatchRunRow r5 = row(5, "5", runErr, (short) 0);

        when(rows.findLiveNotStopRequested(batchId)).thenReturn(List.of(r0, r1, r2, r3, r4, r5));
        doThrow(new ConflictException(new LocalizedMessage("done"))).when(cancellation).cancelRun(ownerId, runConflict);
        doThrow(new NotFoundException(new LocalizedMessage("gone"))).when(cancellation).cancelRun(ownerId, runNotFound);
        doThrow(new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("503")))
                .when(cancellation).cancelRun(ownerId, run503);
        doThrow(new LocalizedStatusException(HttpStatus.BAD_REQUEST, new LocalizedMessage("400")))
                .when(cancellation).cancelRun(ownerId, run400);
        doThrow(new RuntimeException("unexpected")).when(cancellation).cancelRun(ownerId, runErr);
        when(rows.markStopRequested(any(), any())).thenReturn(1);

        dispatcher.dispatch(batchId);

        verify(rows).markStopRequested(eq(r0.getId()), any());
        verify(rows).markStopRequested(eq(r1.getId()), any());
        verify(rows).markStopRequested(eq(r2.getId()), any());
        verify(rows).markStopRequested(eq(r3.getId()), any());
        verify(rows, never()).markStopRequested(eq(r4.getId()), any());
        verify(rows, never()).markStopRequested(eq(r5.getId()), any());
    }
}
