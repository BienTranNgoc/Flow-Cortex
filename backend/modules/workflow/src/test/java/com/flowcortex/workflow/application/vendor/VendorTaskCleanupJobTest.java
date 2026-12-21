package com.flowcortex.workflow.application.vendor;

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

class VendorTaskCleanupJobTest {

    @Test
    void sweepDeletesRowsOlderThanRetentionCutoff() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.update(anyString(), any(MapSqlParameterSource.class))).thenReturn(4);
        Instant now = Instant.parse("2026-06-10T00:00:00Z");
        VendorJobsProperties props = new VendorJobsProperties(
                true, new VendorJobsProperties.Cleanup(true, Duration.ofHours(1)), Duration.ofDays(3));
        VendorTaskCleanupJob job = new VendorTaskCleanupJob(jdbc, props, Clock.fixed(now, ZoneOffset.UTC));

        job.sweep();

        ArgumentCaptor<MapSqlParameterSource> captor = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), captor.capture());
        assertThat(captor.getValue().getValue("cutoff")).isEqualTo(Timestamp.from(now.minus(Duration.ofDays(3))));
    }
}
