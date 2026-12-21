package com.flowcortex.onboarding.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.onboarding.infrastructure.FirstResultRepository.Reported;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

class FirstResultRepositoryTest {

    private static final Instant FINISHED = Instant.parse("2026-11-10T08:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-10T09:00:00Z");

    private NamedParameterJdbcTemplate jdbc;
    private FirstResultRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repository = new FirstResultRepository(jdbc);
    }

    @Test
    void existsReflectsBooleanResult() {
        UUID userId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(Boolean.TRUE, Boolean.FALSE, null);

        assertThat(repository.exists(userId)).isTrue();
        assertThat(repository.exists(userId)).isFalse();
        assertThat(repository.exists(userId)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void insertClaimReturnsReportedOrEmptyOnConflict() throws SQLException {
        UUID userId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("run_id", UUID.class)).thenReturn(runId);
        when(rs.getObject("workflow_id", UUID.class)).thenReturn(workflowId);

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(inv -> {
            RowMapper<Reported> mapper = inv.getArgument(2);
            return List.of(mapper.mapRow(rs, 0));
        });

        Optional<Reported> claimed = repository.insertClaim(userId, runId, workflowId, FINISHED, NOW);
        assertThat(claimed).contains(new Reported(runId, workflowId));

        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        assertThat(repository.insertClaim(userId, runId, workflowId, FINISHED, NOW)).isEmpty();
    }
}
