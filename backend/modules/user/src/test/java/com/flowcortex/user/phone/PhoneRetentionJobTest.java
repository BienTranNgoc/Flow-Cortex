package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class PhoneRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");

    @Test
    void runDeletesExpiredAttemptsAndOutboxEntries() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PhoneRetentionProperties props = new PhoneRetentionProperties(Duration.ofDays(30), Duration.ofDays(7));
        Duration interval = Duration.ofHours(1);
        PhoneRetentionJob job = new PhoneRetentionJob(jdbc, props, Clock.fixed(NOW, ZoneOffset.UTC), interval);

        when(jdbc.update(contains("phone_send_attempt"), eq(Timestamp.from(NOW.minus(Duration.ofDays(30))))))
                .thenReturn(5);
        when(jdbc.update(contains("sms_outbox"), eq(Timestamp.from(NOW.minus(Duration.ofDays(7))))))
                .thenReturn(2);

        assertThat(job.name()).isEqualTo("user.phone-retention");
        assertThat(job.interval()).isEqualTo(interval);

        job.run();

        verify(jdbc).update(contains("phone_send_attempt"), eq(Timestamp.from(NOW.minus(Duration.ofDays(30)))));
        verify(jdbc).update(contains("sms_outbox"), eq(Timestamp.from(NOW.minus(Duration.ofDays(7)))));
    }
}
