package com.flowcortex.entity.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.infrastructure.EntityRunStore.CompletedRun;
import com.flowcortex.shared.web.PageView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class EntityRunStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final EntityRunStore store = new EntityRunStore(jdbc, Clock.fixed(NOW, ZoneOffset.UTC));

    private final UUID runId = UUID.randomUUID();
    private final UUID spaceId = UUID.randomUUID();
    private final UUID entityId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @Test
    void insertLiveIfAbsentSkipsEmptyAndHandlesNullableCompletedAt() {
        assertThat(store.insertLiveIfAbsent(runId, spaceId, List.of(), workflowId, "WF", null)).isEqualTo(0);
        verify(jdbc, never()).update(anyString(), any(SqlParameterSource.class));

        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1);
        assertThat(store.insertLiveIfAbsent(runId, spaceId, List.of(entityId), workflowId, "WF", null)).isEqualTo(1);
        assertThat(store.insertLiveIfAbsent(runId, spaceId, List.of(entityId), workflowId, "WF", NOW)).isEqualTo(1);

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc, org.mockito.Mockito.times(2)).update(anyString(), params.capture());
        assertThat(params.getAllValues().get(0).getValue("completedAt")).isNull();
        assertThat(params.getAllValues().get(1).getValue("completedAt")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void markCompletedUpdatesRows() {
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(2);

        assertThat(store.markCompleted(runId, NOW)).isEqualTo(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void pageCompletedMapsRowsAndHandlesNullTotal() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("run_id", UUID.class)).thenReturn(runId);
        when(rs.getObject("workflow_id", UUID.class)).thenReturn(workflowId);
        when(rs.getString("workflow_name")).thenReturn("Ad Video");
        when(rs.getInt("version")).thenReturn(2);
        when(rs.getTimestamp("completed_at")).thenReturn(Timestamp.from(NOW));

        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class)))
                .thenReturn(1L).thenReturn(null);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<CompletedRun>) inv.getArgument(2)).mapRow(rs, 0)))
                .thenReturn(List.of());

        PageView<CompletedRun> first = store.pageCompleted(entityId, 0, 20);
        PageView<CompletedRun> empty = store.pageCompleted(entityId, 0, 20);

        assertThat(first.total()).isEqualTo(1L);
        assertThat(first.items()).containsExactly(new CompletedRun(runId, workflowId, "Ad Video", 2, NOW));
        assertThat(empty.total()).isEqualTo(0L);
        assertThat(empty.items()).isEmpty();
    }
}
