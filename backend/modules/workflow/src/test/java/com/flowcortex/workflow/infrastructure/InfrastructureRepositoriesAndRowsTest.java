package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.application.RatingDelta;
import com.flowcortex.workflow.domain.ReviewSort;
import com.flowcortex.workflow.domain.RunStatus;
import com.flowcortex.workflow.domain.WorkflowReview;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class InfrastructureRepositoriesAndRowsTest {

    @Test
    void scheduleFireFailStaleMapsObjectArrays() {
        ScheduleFireRepository repo = mock(ScheduleFireRepository.class, CALLS_REAL_METHODS);
        Instant cutoff = Instant.parse("2026-06-01T00:00:00Z");
        UUID fireId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        when(repo.failStaleRows(cutoff)).thenReturn(List.<Object[]>of(new Object[] {fireId, ownerId, wfId}));

        assertThat(repo.failStale(cutoff))
                .containsExactly(new ScheduleFireRepository.StaleFire(fireId, ownerId, wfId));
    }

    @Test
    void batchRunRowClaimNextLocksThenClaimsCapped() {
        BatchRunRowRepository repo = mock(BatchRunRowRepository.class, CALLS_REAL_METHODS);
        UUID batchId = UUID.randomUUID();
        UUID token = UUID.randomUUID();
        UUID rowId = UUID.randomUUID();
        Instant now = Instant.parse("2026-06-01T00:00:00Z");
        when(repo.lockClaims()).thenReturn("ok");
        when(repo.claimCapped(batchId, token, now, 10, 50, 5)).thenReturn(List.of(rowId));

        assertThat(repo.claimNext(batchId, token, now, 10, 50, 5)).containsExactly(rowId);
        verify(repo).lockClaims();
        verify(repo).claimCapped(batchId, token, now, 10, 50, 5);
    }

    @Test
    void workflowReviewPageRoutesBySort() {
        WorkflowReviewRepository repo = mock(WorkflowReviewRepository.class, CALLS_REAL_METHODS);
        UUID wfId = UUID.randomUUID();
        Pageable pageable = PageRequest.of(0, 10);
        WorkflowReview r1 = mock(WorkflowReview.class);
        WorkflowReview r2 = mock(WorkflowReview.class);
        when(repo.pageNewest(wfId, 5, true, false, pageable)).thenReturn(List.of(r1));
        when(repo.pageHelpful(wfId, null, false, true, pageable)).thenReturn(List.of(r2));

        assertThat(repo.page(wfId, 5, true, false, ReviewSort.NEWEST, pageable)).containsExactly(r1);
        assertThat(repo.page(wfId, null, false, true, ReviewSort.HELPFUL, pageable)).containsExactly(r2);
    }

    @Test
    void workflowRatingTotalsAddsDelta() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WorkflowRatingTotals totals = new WorkflowRatingTotals(jdbc);
        UUID wfId = UUID.randomUUID();

        totals.add(wfId, new RatingDelta(1, 5));

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), captor.capture());
        assertThat(captor.getValue().getValue("workflowId")).isEqualTo(wfId);
        assertThat(captor.getValue().getValue("count")).isEqualTo(1);
        assertThat(captor.getValue().getValue("sum")).isEqualTo(5);
    }

    @Test
    void projectionRecordsExposeComponents() {
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        Instant now = Instant.parse("2026-06-01T00:00:00Z");

        BatchRowCounts counts = new BatchRowCounts(id1, 1, 2, 3, 4, 5);
        assertThat(counts.batchId()).isEqualTo(id1);
        assertThat(counts.pending()).isEqualTo(1);
        assertThat(counts.running()).isEqualTo(2);
        assertThat(counts.completed()).isEqualTo(3);
        assertThat(counts.failed()).isEqualTo(4);
        assertThat(counts.cancelled()).isEqualTo(5);

        WorkflowChoice choice = new WorkflowChoice(id1, "Flow");
        assertThat(choice.id()).isEqualTo(id1);
        assertThat(choice.name()).isEqualTo("Flow");

        ScheduleFireRow fireRow = new ScheduleFireRow(null, id1, RunStatus.COMPLETED, now);
        assertThat(fireRow.fire()).isNull();
        assertThat(fireRow.runId()).isEqualTo(id1);
        assertThat(fireRow.runStatus()).isEqualTo(RunStatus.COMPLETED);
        assertThat(fireRow.runDeletedAt()).isEqualTo(now);

        RunHistoryRow historyRow = new RunHistoryRow(null, "Flow");
        assertThat(historyRow.run()).isNull();
        assertThat(historyRow.workflowName()).isEqualTo("Flow");

        RunUsageRow usageRow = new RunUsageRow(id1, id2, "Flow", RunStatus.RUNNING, now);
        assertThat(usageRow.runId()).isEqualTo(id1);
        assertThat(usageRow.workflowId()).isEqualTo(id2);
        assertThat(usageRow.workflowName()).isEqualTo("Flow");
        assertThat(usageRow.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(usageRow.startedAt()).isEqualTo(now);

        RunWithWorkflowName withName = new RunWithWorkflowName(null, "Flow");
        assertThat(withName.run()).isNull();
        assertThat(withName.workflowName()).isEqualTo("Flow");

        BookmarkedWorkflowRow bookmarked = new BookmarkedWorkflowRow(null, now);
        assertThat(bookmarked.workflow()).isNull();
        assertThat(bookmarked.bookmarkedAt()).isEqualTo(now);

        BatchRunRepository.BatchWithWorkflowName batchRow =
                new BatchRunRepository.BatchWithWorkflowName(null, "Flow");
        assertThat(batchRow.batch()).isNull();
        assertThat(batchRow.workflowName()).isEqualTo("Flow");

        WorkflowScheduleRepository.ScheduleWithWorkflowName schedRow =
                new WorkflowScheduleRepository.ScheduleWithWorkflowName(null, "Flow");
        assertThat(schedRow.schedule()).isNull();
        assertThat(schedRow.workflowName()).isEqualTo("Flow");

        WorkflowRunRepository.ChildRef childRef = new WorkflowRunRepository.ChildRef(id1, id2);
        assertThat(childRef.id()).isEqualTo(id1);
        assertThat(childRef.ownerId()).isEqualTo(id2);
    }
}
