package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.AdminWorkflowFilter;
import com.flowcortex.workflow.api.DayCount;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class WorkflowUsageQueriesTest {

    private NamedParameterJdbcTemplate jdbc;
    private WorkflowUsageQueries queries;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        queries = new WorkflowUsageQueries(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageWorkflowsAppliesFiltersEscapesLikeAndMapsRows() throws Exception {
        UUID id = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        Instant created = Instant.parse("2026-05-01T10:00:00Z");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<WorkflowUsageQueries.WorkflowRow> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(id);
            when(rs.getString("name")).thenReturn("Demo");
            when(rs.getObject("owner_id", UUID.class)).thenReturn(owner);
            when(rs.getString("status")).thenReturn("published");
            when(rs.getBoolean("is_shared")).thenReturn(true);
            when(rs.getInt("steps")).thenReturn(3);
            when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(created));
            when(rs.getTimestamp("updated_at")).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });

        List<WorkflowUsageQueries.WorkflowRow> rows = queries.pageWorkflows(
                new AdminWorkflowFilter("published", "100%_\\x", false), 2, 25, Instant.EPOCH);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).createdAt()).isEqualTo(created);
        assertThat(rows.get(0).updatedAt()).isNull();

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(anyString(), captor.capture(), any(RowMapper.class));
        assertThat(captor.getValue().getValue("status")).isEqualTo("published");
        assertThat(captor.getValue().getValue("pattern")).isEqualTo("%100\\%\\_\\\\x%");
        assertThat(captor.getValue().getValue("offset")).isEqualTo(50L);
    }

    @Test
    void countWorkflowsHandlesNullAndNoFilters() {
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(9L, null);

        assertThat(queries.countWorkflows(new AdminWorkflowFilter(null, null, false))).isEqualTo(9L);
        assertThat(queries.countWorkflows(new AdminWorkflowFilter("draft", null, false))).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findWorkflowReturnsFirstOrEmpty() {
        UUID id = UUID.randomUUID();
        WorkflowUsageQueries.WorkflowRow row = new WorkflowUsageQueries.WorkflowRow(
                id, "wf", UUID.randomUUID(), "draft", false, 1, Instant.now(), Instant.now());
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row), List.of());

        assertThat(queries.findWorkflow(id)).contains(row);
        assertThat(queries.findWorkflow(id)).isEmpty();
    }

    @Test
    void runAggregatesShortCircuitsEmptyAndMapsGroupedRows() throws Exception {
        Instant since = Instant.parse("2026-05-01T00:00:00Z");
        assertThat(queries.runAggregates(List.of(), since)).isEmpty();
        verifyNoInteractions(jdbc);

        UUID wfId = UUID.randomUUID();
        Instant lastRun = Instant.parse("2026-05-02T00:00:00Z");
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("workflow_id", UUID.class)).thenReturn(wfId);
            when(rs.getLong("total")).thenReturn(10L);
            when(rs.getLong("recent")).thenReturn(4L);
            when(rs.getTimestamp("last_run_at")).thenReturn(Timestamp.from(lastRun));
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        Map<UUID, WorkflowUsageQueries.RunAggregate> result = queries.runAggregates(List.of(wfId), since);
        assertThat(result).containsEntry(wfId, new WorkflowUsageQueries.RunAggregate(10L, 4L, lastRun));
    }

    @Test
    void statusCountsMapsStatusToCount() throws Exception {
        UUID wfId = UUID.randomUUID();
        doAnswer(inv -> {
            RowCallbackHandler handler = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("status")).thenReturn("completed");
            when(rs.getLong("runs")).thenReturn(7L);
            handler.processRow(rs);
            return null;
        }).when(jdbc).query(anyString(), any(MapSqlParameterSource.class), any(RowCallbackHandler.class));

        assertThat(queries.statusCounts(wfId)).containsEntry("completed", 7L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void dailyCountsAndBuilderTotalsMapRows() throws Exception {
        LocalDate day = LocalDate.of(2026, 5, 10);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<DayCount> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getDate("day")).thenReturn(Date.valueOf(day));
            when(rs.getLong("runs")).thenReturn(5L);
            when(rs.getLong("failed")).thenReturn(1L);
            return List.of(mapper.mapRow(rs, 0));
        });

        Instant start = Instant.parse("2026-05-01T00:00:00Z");
        ZoneId utc = ZoneId.of("UTC");
        assertThat(queries.dailyCounts(UUID.randomUUID(), start, utc))
                .containsExactly(new DayCount(day, 5L, 1L));
        assertThat(queries.dailyCountsForOwner(UUID.randomUUID(), start, utc))
                .containsExactly(new DayCount(day, 5L, 1L));

        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<WorkflowUsageQueries.BuilderTotals> mapper = inv.getArgument(2);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getLong("workflows")).thenReturn(8L);
                    when(rs.getLong("published")).thenReturn(3L);
                    when(rs.getLong("runs")).thenReturn(42L);
                    return mapper.mapRow(rs, 0);
                });

        assertThat(queries.builderTotals(UUID.randomUUID()))
                .isEqualTo(new WorkflowUsageQueries.BuilderTotals(8L, 3L, 42L));
    }
}
