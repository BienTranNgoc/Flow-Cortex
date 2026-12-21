package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class WorkflowReportQueriesTest {

    private NamedParameterJdbcTemplate jdbc;
    private WorkflowReportQueries queries;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        queries = new WorkflowReportQueries(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageAppliesOptionalFiltersEscapesPatternAndMapsRows() throws Exception {
        UUID id = UUID.randomUUID();
        UUID reviewer = UUID.randomUUID();
        UUID reporter = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        Instant created = Instant.parse("2026-05-01T00:00:00Z");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<WorkflowReportQueries.ReportRow> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(id);
            when(rs.getString("reason")).thenReturn("spam");
            when(rs.getString("details")).thenReturn("bad link");
            when(rs.getString("status")).thenReturn("pending");
            when(rs.getString("resolution")).thenReturn(null);
            when(rs.getObject("reviewer_id", UUID.class)).thenReturn(reviewer);
            when(rs.getTimestamp("reviewed_at")).thenReturn(null);
            when(rs.getString("internal_note")).thenReturn("note");
            when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(created));
            when(rs.getObject("reporter_id", UUID.class)).thenReturn(reporter);
            when(rs.getObject("workflow_id", UUID.class)).thenReturn(wfId);
            when(rs.getString("workflow_name")).thenReturn("Spam Flow");
            when(rs.getString("workflow_status")).thenReturn("published");
            when(rs.getString("workflow_visibility")).thenReturn("public");
            when(rs.getString("moderation_status")).thenReturn("active");
            when(rs.getBoolean("workflow_deleted")).thenReturn(false);
            when(rs.getObject("owner_id", UUID.class)).thenReturn(owner);
            return List.of(mapper.mapRow(rs, 0));
        });

        List<WorkflowReportQueries.ReportRow> rows = queries.page("pending", "a%b_\\c", 20, 40L);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).reviewedAt()).isNull();
        assertThat(rows.get(0).createdAt()).isEqualTo(created);

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(anyString(), captor.capture(), any(RowMapper.class));
        assertThat(captor.getValue().getValue("status")).isEqualTo("pending");
        assertThat(captor.getValue().getValue("pattern")).isEqualTo("%a\\%b\\_\\\\c%");
        assertThat(captor.getValue().getValue("limit")).isEqualTo(20);
        assertThat(captor.getValue().getValue("offset")).isEqualTo(40L);
    }

    @Test
    void countHandlesNullAndUnfilteredQueries() {
        when(jdbc.queryForObject(anyString(), any(MapSqlParameterSource.class), eq(Long.class)))
                .thenReturn(4L, null);

        assertThat(queries.count(null, null)).isEqualTo(4L);
        assertThat(queries.count("resolved", "x")).isZero();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsPresentOrEmpty() {
        UUID id = UUID.randomUUID();
        WorkflowReportQueries.ReportRow row = new WorkflowReportQueries.ReportRow(
                id, "spam", null, "pending", null, null, null, null, Instant.now(),
                UUID.randomUUID(), UUID.randomUUID(), "wf", "published", "public", "active", false, UUID.randomUUID());
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of(row), List.of());

        assertThat(queries.find(id)).contains(row);
        assertThat(queries.find(id)).isEmpty();
    }
}
