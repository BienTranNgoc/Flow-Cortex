package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class AssistantRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-10-20T05:00:00Z");

    @Test
    void runPurgesOldConversationsAndQuotaRows() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AssistantRetentionJob job = new AssistantRetentionJob(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC),
                Duration.ofHours(1));

        Timestamp conversationCutoff = Timestamp.from(NOW.minus(AssistantRetentionJob.CONVERSATION_RETENTION));
        LocalDate quotaCutoff = LocalDate.now(Clock.fixed(NOW, ZoneOffset.UTC).withZone(QuotaService.DAY_ZONE))
                .minusDays(AssistantRetentionJob.QUOTA_DAYS_KEPT);
        when(jdbcTemplate.update("DELETE FROM support_ai_conversation WHERE last_message_at < ?", conversationCutoff))
                .thenReturn(4);
        when(jdbcTemplate.update("DELETE FROM support_quota_usage WHERE day < ?", quotaCutoff)).thenReturn(9);

        assertThat(job.name()).isEqualTo("support.assistant-retention");
        assertThat(job.interval()).isEqualTo(Duration.ofHours(1));

        job.run();

        verify(jdbcTemplate).update("DELETE FROM support_ai_conversation WHERE last_message_at < ?",
                conversationCutoff);
        verify(jdbcTemplate).update("DELETE FROM support_quota_usage WHERE day < ?", quotaCutoff);
    }
}
