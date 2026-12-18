package com.flowcortex.jobs.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.jobs.infrastructure.ScheduledJobRepository.Outcome;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class ScheduledJobRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private NamedParameterJdbcTemplate jdbc;
    private ScheduledJobRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repository = new ScheduledJobRepository(jdbc);
    }

    @Test
    void registerUpsertsJobRowWithIntervalAndTimestamp() {
        repository.register("job.a", Duration.ofSeconds(30), NOW);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());

        assertThat(sql.getValue()).contains("INSERT INTO scheduled_job", "ON CONFLICT (name) DO UPDATE");
        assertThat(params.getValue().getValue("name")).isEqualTo("job.a");
        assertThat(params.getValue().getValue("interval")).isEqualTo(30_000L);
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void claimReturnsTrueOnlyWhenOneRowUpdated() {
        UUID token = UUID.randomUUID();
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        boolean claimed = repository.claim("job.a", token, "node-1", NOW, Duration.ofMinutes(5));

        assertThat(claimed).isTrue();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());

        assertThat(sql.getValue()).contains("UPDATE scheduled_job SET lease_token = :token", "lease_until <=");
        assertThat(params.getValue().getValue("name")).isEqualTo("job.a");
        assertThat(params.getValue().getValue("token")).isEqualTo(token);
        assertThat(params.getValue().getValue("owner")).isEqualTo("node-1");
        assertThat(params.getValue().getValue("leaseMs")).isEqualTo(300_000L);
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(0);
        assertThat(repository.claim("job.a", token, "node-1", NOW, Duration.ofMinutes(5))).isFalse();
    }

    @Test
    void releaseClearsLeaseMatchingToken() {
        UUID token = UUID.randomUUID();
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        assertThat(repository.release("job.a", token, NOW)).isTrue();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());

        assertThat(sql.getValue()).contains("lease_token = NULL", "WHERE name = :name AND lease_token = :token");
        assertThat(params.getValue().getValue("name")).isEqualTo("job.a");
        assertThat(params.getValue().getValue("token")).isEqualTo(token);
        assertThat(params.getValue().getValue("now")).isEqualTo(Timestamp.from(NOW));

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(0);
        assertThat(repository.release("job.a", token, NOW)).isFalse();
    }

    @Test
    void finishRecordsOutcomeAndErrorMatchingToken() {
        UUID token = UUID.randomUUID();
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(1);

        assertThat(repository.finish("job.a", token, NOW, Outcome.FAILED, "IllegalStateException")).isTrue();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(sql.capture(), params.capture());

        assertThat(sql.getValue()).contains("last_outcome = :outcome", "last_error = :error",
                "WHERE name = :name AND lease_token = :token");
        assertThat(params.getValue().getValue("name")).isEqualTo("job.a");
        assertThat(params.getValue().getValue("token")).isEqualTo(token);
        assertThat(params.getValue().getValue("end")).isEqualTo(Timestamp.from(NOW));
        assertThat(params.getValue().getValue("outcome")).isEqualTo("failed");
        assertThat(params.getValue().getValue("error")).isEqualTo("IllegalStateException");

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(0);
        assertThat(repository.finish("job.a", token, NOW, Outcome.SUCCEEDED, null)).isFalse();
    }
}
