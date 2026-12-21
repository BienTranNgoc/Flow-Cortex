package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.api.RunRecordStep;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class RunRecordQueriesTest {

    private NamedParameterJdbcTemplate jdbc;
    private RunRecordQueries queries;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        queries = new RunRecordQueries(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findRunMapsFinishedAndUnfinishedRowsAndEmpty() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        Instant finished = Instant.parse("2026-06-01T01:00:00Z");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RunRecordQueries.RunRow> mapper = inv.getArgument(2);
            ResultSet rs1 = mock(ResultSet.class);
            when(rs1.getObject("id", UUID.class)).thenReturn(runId);
            when(rs1.getObject("owner_id", UUID.class)).thenReturn(ownerId);
            when(rs1.getObject("workflow_id", UUID.class)).thenReturn(wfId);
            when(rs1.getString("workflow_name")).thenReturn("Ad Video");
            when(rs1.getString("status")).thenReturn("completed");
            when(rs1.getString("input")).thenReturn("{}");
            when(rs1.getString("product_name")).thenReturn("Widget");
            when(rs1.getTimestamp("finished_at")).thenReturn(Timestamp.from(finished));
            return List.of(mapper.mapRow(rs1, 0));
        });

        assertThat(queries.findRun(runId)).contains(new RunRecordQueries.RunRow(
                runId, ownerId, wfId, "Ad Video", "completed", "{}", "Widget", finished));

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RunRecordQueries.RunRow> mapper = inv.getArgument(2);
            ResultSet rs2 = mock(ResultSet.class);
            when(rs2.getObject("id", UUID.class)).thenReturn(runId);
            when(rs2.getTimestamp("finished_at")).thenReturn(null);
            return List.of(mapper.mapRow(rs2, 0));
        });
        assertThat(queries.findRun(runId)).get().extracting(RunRecordQueries.RunRow::finishedAt).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void findStepsMapsStepRows() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<RunRecordStep> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(stepId);
            when(rs.getInt("step_order")).thenReturn(2);
            when(rs.getString("type")).thenReturn("GENERATE_VIDEO");
            when(rs.getShort("attempt")).thenReturn((short) 1);
            return List.of(mapper.mapRow(rs, 0));
        });

        assertThat(queries.findSteps(runId))
                .containsExactly(new RunRecordStep(stepId, 2, "GENERATE_VIDEO", (short) 1));
    }
}
