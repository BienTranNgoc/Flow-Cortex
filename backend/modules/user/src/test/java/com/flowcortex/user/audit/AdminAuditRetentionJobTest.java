package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class AdminAuditRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-11-15T12:00:00Z");

    @Test
    void exposesJobMetadataAndClearsOriginOlderThanRetention() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        AdminAuditRetentionProperties props = new AdminAuditRetentionProperties(
                Duration.ofDays(30), Duration.ofHours(6));
        AdminAuditRetentionJob job = new AdminAuditRetentionJob(jdbc, props, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(job.name()).isEqualTo("user.admin-audit-origin-retention");
        assertThat(job.interval()).isEqualTo(Duration.ofHours(6));

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(7);
        job.run();

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("cutoff")).isEqualTo(Timestamp.from(NOW.minus(Duration.ofDays(30))));
    }
}
