package com.flowcortex.workflow.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.ActivityCursor;
import com.flowcortex.user.api.UserActivityItem;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class WorkflowActivitySourcesTest {

    @Test
    @SuppressWarnings("unchecked")
    void workflowsSourceQueriesAndMapsRows() throws Exception {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID ownerId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-12-01T10:00:00Z");

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(wfId);
        when(rs.getString("id")).thenReturn(wfId.toString());
        when(rs.getString("name")).thenReturn("Daily Summary");
        when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(createdAt));

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            MapSqlParameterSource params = inv.getArgument(1);
            RowMapper<UserActivityItem> mapper = inv.getArgument(2);
            assertThat(sql).contains("FROM workflow WHERE owner_id = :owner");
            assertThat(params.getValue("owner")).isEqualTo(ownerId);
            assertThat(params.getValue("limit")).isEqualTo(10);
            return List.of(mapper.mapRow(rs, 0));
        });

        WorkflowActivitySources.Workflows source = new WorkflowActivitySources.Workflows(jdbc);
        assertThat(source.source()).isEqualTo("workflow");

        List<UserActivityItem> firstPage = source.page(ownerId, null, 10);
        assertThat(firstPage).hasSize(1);
        UserActivityItem item = firstPage.get(0);
        assertThat(item.id()).isEqualTo(wfId);
        assertThat(item.source()).isEqualTo("workflow");
        assertThat(item.action()).isEqualTo("workflow.create");
        assertThat(item.objectId()).isEqualTo(wfId.toString());
        assertThat(item.objectLabel()).isEqualTo("Daily Summary");
        assertThat(item.occurredAt()).isEqualTo(createdAt);

        ActivityCursor cursor = new ActivityCursor(createdAt, "workflow", wfId);
        List<UserActivityItem> nextPage = source.page(ownerId, cursor, 10);
        assertThat(nextPage).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void runsSourceQueriesAndMapsRows() throws Exception {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        UUID ownerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant startedAt = Instant.parse("2026-12-01T11:00:00Z");

        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(runId);
        when(rs.getString("workflow_id")).thenReturn(wfId.toString());
        when(rs.getString("name")).thenReturn("Ad Video");
        when(rs.getString("status")).thenReturn("completed");
        when(rs.getTimestamp("started_at")).thenReturn(Timestamp.from(startedAt));

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            MapSqlParameterSource params = inv.getArgument(1);
            RowMapper<UserActivityItem> mapper = inv.getArgument(2);
            assertThat(sql).contains("FROM workflow_run r JOIN workflow w");
            assertThat(params.getValue("owner")).isEqualTo(ownerId);
            assertThat(params.getValue("limit")).isEqualTo(5);
            assertThat(sql).contains("r.workflow_id <> :film");
            assertThat(params.getValue("film")).isEqualTo(com.flowcortex.workflow.api.FilmWorkflow.ID);
            return List.of(mapper.mapRow(rs, 0));
        });

        WorkflowActivitySources.Runs source = new WorkflowActivitySources.Runs(jdbc);
        assertThat(source.source()).isEqualTo("workflow_run");

        List<UserActivityItem> items = source.page(ownerId, null, 5);
        assertThat(items).hasSize(1);
        UserActivityItem item = items.get(0);
        assertThat(item.id()).isEqualTo(runId);
        assertThat(item.source()).isEqualTo("workflow_run");
        assertThat(item.action()).isEqualTo("workflow_run.start");
        assertThat(item.objectId()).isEqualTo(wfId.toString());
        assertThat(item.objectLabel()).isEqualTo("Ad Video");
        assertThat(item.status()).isEqualTo("completed");
        assertThat(item.occurredAt()).isEqualTo(startedAt);
    }
}
