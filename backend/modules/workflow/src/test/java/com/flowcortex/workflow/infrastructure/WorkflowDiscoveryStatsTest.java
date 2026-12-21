package com.flowcortex.workflow.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

class WorkflowDiscoveryStatsTest {

    private NamedParameterJdbcTemplate jdbc;
    private PlatformTransactionManager txManager;
    private WorkflowDiscoveryStats stats;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(new SimpleTransactionStatus());
        stats = new WorkflowDiscoveryStats(jdbc, txManager, false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void computeMapsCountsRows() throws Exception {
        UUID wfId = UUID.randomUUID();
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<WorkflowDiscoveryStats.Counts> mapper = inv.getArgument(2);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getObject("id", UUID.class)).thenReturn(wfId);
            when(rs.getInt("runners_7d")).thenReturn(5);
            when(rs.getInt("saves_7d")).thenReturn(2);
            when(rs.getInt("members_30d")).thenReturn(11);
            return List.of(mapper.mapRow(rs, 0));
        });

        List<WorkflowDiscoveryStats.Counts> result = stats.compute(Instant.parse("2026-06-01T00:00:00Z"));
        assertThat(result).containsExactly(new WorkflowDiscoveryStats.Counts(wfId, 5, 2, 11));
    }

    @Test
    void upsertBatchesInChunksOfBatchSize() {
        List<WorkflowDiscoveryStats.Row> rows = new ArrayList<>();
        for (int i = 0; i < WorkflowDiscoveryStats.BATCH_SIZE + 2; i++) {
            rows.add(new WorkflowDiscoveryStats.Row(UUID.randomUUID(), i, 1, 2, 3));
        }

        stats.upsert(List.of(), Instant.parse("2026-06-01T00:00:00Z"));
        stats.upsert(rows, Instant.parse("2026-06-01T00:00:00Z"));

        verify(jdbc, times(2)).batchUpdate(anyString(), any(SqlParameterSource[].class));
    }

    @Test
    void removeOutsideCatalogueReturnsDeletedCount() {
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(3);

        assertThat(stats.removeOutsideCatalogue()).isEqualTo(3);
    }
}
