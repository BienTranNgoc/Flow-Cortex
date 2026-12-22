package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.batch.BatchFormat;
import com.flowcortex.workflow.api.batch.BatchRequestException;
import com.flowcortex.workflow.api.batch.BatchRowView;
import com.flowcortex.workflow.api.batch.BatchView;
import com.flowcortex.workflow.api.batch.CreateBatch;
import com.flowcortex.workflow.domain.BatchRun;
import com.flowcortex.workflow.domain.BatchRunRow;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.BatchRowCounts;
import com.flowcortex.workflow.infrastructure.BatchRunRepository;
import com.flowcortex.workflow.infrastructure.BatchRunRepository.BatchWithWorkflowName;
import com.flowcortex.workflow.infrastructure.BatchRunRowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class BatchRunServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private BatchRunRepository batches;
    private BatchRunRowRepository rows;
    private WorkflowRepository workflows;
    private WorkflowRunRepository runs;
    private RunStartPreflight preflight;
    private StepExecutorRegistry registry;
    private TransactionTemplate transactions;
    private ApplicationEventPublisher events;
    private JdbcTemplate jdbc;
    private final DeliveryRepeats repeats = mock(DeliveryRepeats.class);
    private BatchRunServiceImpl service;

    private final UUID callerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        batches = mock(BatchRunRepository.class);
        rows = mock(BatchRunRowRepository.class);
        workflows = mock(WorkflowRepository.class);
        runs = mock(WorkflowRunRepository.class);
        preflight = mock(RunStartPreflight.class);
        registry = mock(StepExecutorRegistry.class);
        transactions = mock(TransactionTemplate.class);
        events = mock(ApplicationEventPublisher.class);
        jdbc = mock(JdbcTemplate.class);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        doAnswer(inv -> {
            Consumer<TransactionStatus> action = inv.getArgument(0);
            action.accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());

        when(transactions.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(mock(TransactionStatus.class));
        });

        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(1);
            handler.processRow(mock(ResultSet.class));
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any());

        service = new BatchRunServiceImpl(batches, rows, workflows, runs, preflight, registry, repeats,
                transactions, events, jdbc, clock);
    }

    private Workflow mockWorkflow(String name) {
        Workflow wf = mock(Workflow.class);
        when(wf.getId()).thenReturn(workflowId);
        when(wf.getName()).thenReturn(name);
        return wf;
    }

    private WorkflowStep mockStep(String type) {
        WorkflowStep step = mock(WorkflowStep.class);
        when(step.getType()).thenReturn(type);
        return step;
    }

    private BatchRun newBatch(UUID id, String status, Instant finishedAt, String name) {
        BatchRun batch = new BatchRun(id, callerId, workflowId, null, name, (short) 2, true, 3, NOW);
        ReflectionTestUtils.setField(batch, "status", status);
        ReflectionTestUtils.setField(batch, "finishedAt", finishedAt);
        return batch;
    }

    private BatchRunRow newRow(UUID batchId, int index, String input, String status, UUID runId) {
        BatchRunRow row = new BatchRunRow(UUID.randomUUID(), batchId, index, null, input);
        ReflectionTestUtils.setField(row, "status", status);
        ReflectionTestUtils.setField(row, "runId", runId);
        return row;
    }

    @Test
    void createWithRowsStoresBatchAndPublishesEvent() {
        Workflow wf = mockWorkflow("My Workflow");
        WorkflowStep step = mockStep("llm_text");
        when(preflight.resolve(callerId, workflowId)).thenReturn(wf);
        when(preflight.checkStepsWithoutClaim(callerId, wf, true)).thenReturn(List.of(step));
        when(registry.isRemote("llm_text")).thenReturn(false);
        when(batches.countUnfinishedByOwner(callerId)).thenReturn(0L);

        CreateBatch req = new CreateBatch(List.of("a", "b"), null, null, false, "  My Batch  ", 2, true);
        BatchView view = service.create(callerId, workflowId, req);

        assertThat(view.workflowId()).isEqualTo(workflowId);
        assertThat(view.workflowName()).isEqualTo("My Workflow");
        assertThat(view.name()).isEqualTo("My Batch");
        assertThat(view.status()).isEqualTo(BatchRun.RUNNING);
        assertThat(view.concurrency()).isEqualTo(2);
        assertThat(view.totalRows()).isEqualTo(2);
        assertThat(view.pendingRows()).isEqualTo(2);
        verify(batches).save(any(BatchRun.class));
        verify(rows).saveAll(anyList());
        verify(events).publishEvent(any(BatchDispatchRequested.class));
    }

    @Test
    void createWithFormatsAndBlankNameAndEmptySteps() {
        Workflow wf = mockWorkflow("WF");
        when(preflight.resolve(callerId, workflowId)).thenReturn(wf);
        when(preflight.checkStepsWithoutClaim(callerId, wf, false)).thenReturn(List.of());
        when(batches.countUnfinishedByOwner(callerId)).thenReturn(0L);

        BatchView csv = service.create(callerId, workflowId,
                new CreateBatch(null, "h1\nv1\nv2", BatchFormat.CSV, true, "   ", null, false));
        assertThat(csv.name()).isNull();
        assertThat(csv.totalRows()).isEqualTo(2);

        BatchView json = service.create(callerId, workflowId,
                new CreateBatch(null, "[\"x\"]", BatchFormat.JSON, false, null, 1, false));
        assertThat(json.totalRows()).isEqualTo(1);

        BatchView jsonl = service.create(callerId, workflowId,
                new CreateBatch(null, "{\"a\":1}\n{\"a\":2}", BatchFormat.JSONL, false, "JL", 1, false));
        assertThat(jsonl.totalRows()).isEqualTo(2);
    }

    @Test
    void createRejectsAllInvalidInputReasons() {
        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(null, null, null, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(null, "{}", BatchFormat.JSON, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(List.of(), null, null, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        List<String> tooMany = IntStream.range(0, BatchInput.MAX_ROWS + 1).mapToObj(String::valueOf).toList();
        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(tooMany, null, null, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        String longRow = "x".repeat(BatchInput.MAX_ROW_LENGTH + 1);
        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(List.of(longRow), null, null, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        String chunk = "y".repeat(BatchInput.MAX_ROW_LENGTH);
        int countForTooLong = (BatchInput.MAX_TOTAL_LENGTH / BatchInput.MAX_ROW_LENGTH) + 2;
        List<String> tooLongRows = IntStream.range(0, countForTooLong).mapToObj(i -> chunk).toList();
        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(tooLongRows, null, null, false, null, 1, false)))
                .isInstanceOf(BatchRequestException.class);

        assertThatThrownBy(() -> service.create(callerId, workflowId,
                new CreateBatch(List.of("ok"), null, null, false, null, BatchInput.MAX_CONCURRENCY + 1, false)))
                .isInstanceOf(BatchRequestException.class);
    }

    @Test
    void createRefusesRemoteFirstStepAndTooManyUnfinished() {
        Workflow wf = mockWorkflow("RemoteWF");
        WorkflowStep remoteStep = mockStep("remote_step");
        when(preflight.resolve(callerId, workflowId)).thenReturn(wf);
        when(preflight.checkStepsWithoutClaim(callerId, wf, false)).thenReturn(List.of(remoteStep));
        when(registry.isRemote("remote_step")).thenReturn(true);

        CreateBatch req = new CreateBatch(List.of("a"), null, null, false, "B", 1, false);
        assertThatThrownBy(() -> service.create(callerId, workflowId, req))
                .isInstanceOf(UnprocessableEntityException.class);

        when(registry.isRemote("remote_step")).thenReturn(false);
        when(batches.countUnfinishedByOwner(callerId)).thenReturn((long) BatchRunServiceImpl.MAX_UNFINISHED_BATCHES);
        assertThatThrownBy(() -> service.create(callerId, workflowId, req))
                .isInstanceOf(ConflictException.class);

        when(batches.countUnfinishedByOwner(callerId))
                .thenReturn(0L)
                .thenReturn((long) BatchRunServiceImpl.MAX_UNFINISHED_BATCHES);
        assertThatThrownBy(() -> service.create(callerId, workflowId, req))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void listHandlesStatusFilteringCountsAndEmptyPage() {
        UUID b1 = UUID.randomUUID();
        UUID b2 = UUID.randomUUID();
        BatchRun batch1 = newBatch(b1, BatchRun.RUNNING, null, "B1");
        BatchRun batch2 = newBatch(b2, BatchRun.PAUSED, null, "B2");

        when(batches.findPageByOwner(callerId, workflowId, null, PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(
                        new BatchWithWorkflowName(batch1, "WF1"),
                        new BatchWithWorkflowName(batch2, "WF2"))));
        when(rows.countsFor(List.of(b1, b2)))
                .thenReturn(List.of(new BatchRowCounts(b1, 1, 1, 1, 0, 0)));

        PageView<BatchView> page = service.list(callerId, workflowId, null, 0, 10);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).runningRows()).isEqualTo(1);
        assertThat(page.items().get(1).runningRows()).isEqualTo(0);

        when(batches.findPageByOwner(callerId, null, "running", PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of()));
        PageView<BatchView> empty = service.list(callerId, null, "running", 0, 10);
        assertThat(empty.items()).isEmpty();
        verify(rows, never()).countsFor(List.of());

        assertThatThrownBy(() -> service.list(callerId, null, "bogus", 0, 10))
                .isInstanceOf(BatchRequestException.class);
    }

    @Test
    void getReturnsViewOrThrowsNotFound() {
        UUID batchId = UUID.randomUUID();
        BatchRun batch = newBatch(batchId, BatchRun.RUNNING, null, "B");
        Workflow wf = mockWorkflow("WF");
        when(batches.findByIdAndOwnerId(batchId, callerId)).thenReturn(Optional.of(batch));
        when(workflows.findById(workflowId)).thenReturn(Optional.of(wf));
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of());

        BatchView view = service.get(callerId, batchId);
        assertThat(view.workflowName()).isEqualTo("WF");

        when(workflows.findById(workflowId)).thenReturn(Optional.empty());
        assertThat(service.get(callerId, batchId).workflowName()).isNull();

        UUID missing = UUID.randomUUID();
        when(batches.findByIdAndOwnerId(missing, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(callerId, missing)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void rowsValidatesStatusAndMapsStartingToPending() {
        UUID batchId = UUID.randomUUID();
        BatchRun batch = newBatch(batchId, BatchRun.RUNNING, null, "B");
        when(batches.findByIdAndOwnerId(batchId, callerId)).thenReturn(Optional.of(batch));

        BatchRunRow row = newRow(batchId, 0, "hello", BatchRunRow.STARTING, null);
        when(rows.findPage(batchId, null, PageRequest.of(0, 5)))
                .thenReturn(new PageImpl<>(List.of(row)));

        PageView<BatchRowView> all = service.rows(callerId, batchId, null, 0, 5);
        assertThat(all.items()).singleElement().satisfies(v -> assertThat(v.status()).isEqualTo("pending"));

        when(rows.findPage(batchId, "failed", PageRequest.of(0, 5)))
                .thenReturn(new PageImpl<>(List.of()));
        assertThat(service.rows(callerId, batchId, "failed", 0, 5).items()).isEmpty();

        assertThatThrownBy(() -> service.rows(callerId, batchId, "starting", 0, 5))
                .isInstanceOf(BatchRequestException.class);
    }

    @Test
    void pauseResumeAndCancelHandleSuccessAndConflict() {
        UUID batchId = UUID.randomUUID();
        BatchRun running = newBatch(batchId, BatchRun.RUNNING, null, "B");
        when(batches.findByIdAndOwnerId(batchId, callerId)).thenReturn(Optional.of(running));
        when(workflows.findById(workflowId)).thenReturn(Optional.empty());
        when(rows.countsFor(List.of(batchId))).thenReturn(List.of());

        when(batches.pause(batchId, callerId, BatchStatus.PAUSE_MEMBER)).thenReturn(1);
        assertThat(service.pause(callerId, batchId).id()).isEqualTo(batchId);

        when(batches.pause(batchId, callerId, BatchStatus.PAUSE_MEMBER)).thenReturn(0);
        assertThatThrownBy(() -> service.pause(callerId, batchId)).isInstanceOf(ConflictException.class);

        when(batches.resume(batchId, callerId)).thenReturn(1);
        assertThat(service.resume(callerId, batchId).id()).isEqualTo(batchId);
        verify(events).publishEvent(new BatchDispatchRequested(batchId));

        when(batches.resume(batchId, callerId)).thenReturn(0);
        assertThatThrownBy(() -> service.resume(callerId, batchId)).isInstanceOf(ConflictException.class);

        when(batches.cancel(batchId, callerId, BatchStatus.CANCEL_MEMBER)).thenReturn(1);
        assertThat(service.cancel(callerId, batchId).id()).isEqualTo(batchId);
        verify(rows).cancelOpen(batchId, NOW);

        when(batches.cancel(batchId, callerId, BatchStatus.CANCEL_MEMBER)).thenReturn(0);
        assertThatThrownBy(() -> service.cancel(callerId, batchId)).isInstanceOf(ConflictException.class);
    }

    /** The second failed row never started a run of its own, so the run it retried is still the one that may have sent. */
    @Test
    void aRetryThatMaySendAgainNeedsTheConfirmationAndKeepsTheRunOfEachRow() {
        UUID parentId = UUID.randomUUID();
        UUID sentRun = UUID.randomUUID();
        UUID olderRun = UUID.randomUUID();
        BatchRun finished = newBatch(parentId, BatchRun.COMPLETED_WITH_ERRORS, NOW, "Parent");
        when(batches.findByIdAndOwnerId(parentId, callerId)).thenReturn(Optional.of(finished));
        BatchRunRow neverStarted = newRow(parentId, 1, "b", BatchRunRow.FAILED, null);
        ReflectionTestUtils.setField(neverStarted, "retryOfRunId", olderRun);
        when(rows.findFailedOrdered(parentId)).thenReturn(
                List.of(newRow(parentId, 0, "a", BatchRunRow.FAILED, sentRun), neverStarted));
        Workflow wf = mockWorkflow("WF");
        List<WorkflowStep> steps = List.of(mockStep("echo"), mockStep("slack.deliver"));
        when(preflight.resolve(callerId, workflowId)).thenReturn(wf);
        when(preflight.checkStepsWithoutClaim(callerId, wf, true)).thenReturn(steps);
        UnprocessableEntityException asks = new UnprocessableEntityException(
                new LocalizedMessage("workflow.batch.noFailedRows"), DeliveryRepeats.CODE);
        doThrow(asks).when(repeats).requireNothingSentByRuns(List.of(sentRun, olderRun));

        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isSameAs(asks);
        verify(batches, never()).save(any());

        service.retry(callerId, parentId, true);

        ArgumentCaptor<BatchRun> batch = ArgumentCaptor.captor();
        verify(batches).save(batch.capture());
        assertThat(batch.getValue().getRepeatConfirmedAt()).isEqualTo(NOW);
        ArgumentCaptor<List<BatchRunRow>> stored = ArgumentCaptor.captor();
        verify(rows).saveAll(stored.capture());
        assertThat(stored.getValue()).extracting(BatchRunRow::getRetryOfRunId).containsExactly(sentRun, olderRun);
        assertThat(stored.getValue()).extracting(BatchRunRow::getSourceRowIndex).containsExactly(0, 1);
    }

    @Test
    void retryValidatesParentFiltersRowsTruncatesNameAndHandlesRaces() {
        UUID parentId = UUID.randomUUID();
        BatchRun unfinished = newBatch(parentId, BatchRun.RUNNING, null, "Parent");
        when(batches.findByIdAndOwnerId(parentId, callerId)).thenReturn(Optional.of(unfinished));
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isInstanceOf(ConflictException.class);

        BatchRun finished = newBatch(parentId, BatchRun.COMPLETED_WITH_ERRORS, NOW, "Parent");
        when(batches.findByIdAndOwnerId(parentId, callerId)).thenReturn(Optional.of(finished));
        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(parentId))).thenReturn(List.of(UUID.randomUUID()));
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isInstanceOf(ConflictException.class);

        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(parentId))).thenReturn(List.of());
        when(rows.findFailedOrdered(parentId)).thenReturn(List.of());
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isInstanceOf(UnprocessableEntityException.class);

        UUID errorRunId = UUID.randomUUID();
        UUID completedRunId = UUID.randomUUID();
        UUID missingRunId = UUID.randomUUID();
        BatchRunRow rNull = newRow(parentId, 0, "in0", BatchRunRow.FAILED, null);
        BatchRunRow rErr = newRow(parentId, 1, "in1", BatchRunRow.FAILED, errorRunId);
        BatchRunRow rDone = newRow(parentId, 2, "in2", BatchRunRow.FAILED, completedRunId);
        BatchRunRow rMissing = newRow(parentId, 3, "in3", BatchRunRow.FAILED, missingRunId);

        WorkflowRun errRun = mock(WorkflowRun.class);
        when(errRun.getId()).thenReturn(errorRunId);
        when(errRun.getStatus()).thenReturn(RunStatus.ERROR);
        WorkflowRun doneRun = mock(WorkflowRun.class);
        when(doneRun.getId()).thenReturn(completedRunId);
        when(doneRun.getStatus()).thenReturn(RunStatus.COMPLETED);

        when(rows.findFailedOrdered(parentId)).thenReturn(List.of(rNull, rErr, rDone, rMissing));
        when(runs.findAllById(Set.of(errorRunId, completedRunId, missingRunId))).thenReturn(List.of(errRun, doneRun));

        Workflow wf = mockWorkflow("WF");
        when(preflight.resolve(callerId, workflowId)).thenReturn(wf);
        when(preflight.checkStepsWithoutClaim(callerId, wf, true)).thenReturn(List.of());
        when(batches.countUnfinishedByOwner(callerId)).thenReturn(0L);

        BatchView retried = service.retry(callerId, parentId, false);
        assertThat(retried.parentBatchId()).isEqualTo(parentId);
        assertThat(retried.name()).isEqualTo("Parent (retry)");
        assertThat(retried.totalRows()).isEqualTo(3);

        BatchRun unnamed = newBatch(parentId, BatchRun.COMPLETED_WITH_ERRORS, NOW, null);
        when(batches.findByIdAndOwnerId(parentId, callerId)).thenReturn(Optional.of(unnamed));
        assertThat(service.retry(callerId, parentId, false).name()).isEqualTo("Retry");

        String longName = "a".repeat(200);
        BatchRun longNamed = newBatch(parentId, BatchRun.COMPLETED_WITH_ERRORS, NOW, longName);
        when(batches.findByIdAndOwnerId(parentId, callerId)).thenReturn(Optional.of(longNamed));
        assertThat(service.retry(callerId, parentId, false).name()).isEqualTo("a".repeat(192) + " (retry)");

        DataIntegrityViolationException otherConstraint = new DataIntegrityViolationException(
                "other", new RuntimeException((String) null));
        doThrow(otherConstraint).when(batches).save(any());
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isSameAs(otherConstraint);

        DataIntegrityViolationException parentConflict = new DataIntegrityViolationException(
                "outer", new RuntimeException("violates uq_batch_run_parent"));
        doThrow(parentConflict).when(batches).save(any());
        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(parentId)))
                .thenReturn(List.of())
                .thenReturn(List.of(UUID.randomUUID()));
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isInstanceOf(ConflictException.class);

        when(jdbc.queryForList(anyString(), eq(UUID.class), eq(parentId))).thenReturn(List.of());
        assertThatThrownBy(() -> service.retry(callerId, parentId, false)).isSameAs(parentConflict);
    }
}
