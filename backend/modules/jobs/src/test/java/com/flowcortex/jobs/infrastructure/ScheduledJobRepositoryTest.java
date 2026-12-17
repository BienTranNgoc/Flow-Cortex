package com.flowcortex.jobs.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.jobs.infrastructure.ScheduledJobRepository.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class ScheduledJobRepositoryTest {

    private NamedParameterJdbcTemplate jdbc;
    private ScheduledJobRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(NamedParameterJdbcTemplate.class);
        repository = new ScheduledJobRepository(jdbc);
    }

    @Test
    void registerUpsertsJobRow() {
        repository.register("job.a", Duration.ofSeconds(30), Instant.parse("2026-01-01T00:00:00Z"));
        verify(jdbc).update(anyString(), any(MapSqlParameterSource.class));
    }

    @Test
    void claimReleaseAndFinishReflectUpdatedRowCount() {
        UUID token = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class)))
                .thenReturn(1)
                .thenReturn(0)
                .thenReturn(1)
                .thenReturn(0)
                .thenReturn(1)
                .thenReturn(0);

        assertThat(repository.claim("job.a", token, "node-1", now, Duration.ofMinutes(5))).isTrue();
        assertThat(repository.claim("job.a", token, "node-1", now, Duration.ofMinutes(5))).isFalse();

        assertThat(repository.release("job.a", token, now)).isTrue();
        assertThat(repository.release("job.a", token, now)).isFalse();

        assertThat(repository.finish("job.a", token, now, Outcome.SUCCEEDED, null)).isTrue();
        assertThat(repository.finish("job.a", token, now, Outcome.FAILED, "IllegalStateException")).isFalse();
    }
}
