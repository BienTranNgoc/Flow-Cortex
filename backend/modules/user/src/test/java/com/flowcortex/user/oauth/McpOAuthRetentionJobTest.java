package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.application.RateLimit;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class McpOAuthRetentionJobTest {

    @Test
    void deletesExpiredRowsOnRun() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        McpOAuthProperties props = new McpOAuthProperties(
                true, true, "https://app.example.com",
                new RateLimit(10, Duration.ofMinutes(1)),
                new RateLimit(10, Duration.ofMinutes(1)),
                Duration.ofHours(1));
        Instant now = Instant.parse("2026-03-01T12:00:00Z");
        McpOAuthRetentionJob job = new McpOAuthRetentionJob(
                jdbc, props, Clock.fixed(now, ZoneOffset.UTC), Duration.ofDays(7));

        assertThat(job.name()).isEqualTo("user.mcp-oauth-retention");
        assertThat(job.interval()).isEqualTo(Duration.ofHours(1));

        when(jdbc.update(anyString(), any(Timestamp.class), any(Timestamp.class))).thenReturn(1);
        when(jdbc.update(anyString(), any(Timestamp.class))).thenReturn(2);

        job.run();

        Timestamp spentBefore = Timestamp.from(now.minus(Duration.ofDays(1)));
        verify(jdbc).update(anyString(), eq(spentBefore), eq(spentBefore));
        verify(jdbc).update(anyString(), eq(Timestamp.from(now.minus(Duration.ofDays(30)))));
        verify(jdbc).update(anyString(), eq(Timestamp.from(now.minus(Duration.ofDays(7)))));
        verify(jdbc).update(anyString(), eq(Timestamp.from(now)));
    }

    private static Timestamp any(Class<Timestamp> type) {
        return org.mockito.ArgumentMatchers.any(type);
    }
}
