package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AuditLogCsvTest {

    @Test
    void formatsHeaderRowsAndFileName() {
        assertThat(AuditLogCsv.header()).startsWith("Time,Actor ID,Actor email").endsWith("\r\n");
        assertThat(AuditLogCsv.fileName(Instant.parse("2026-11-15T09:05:00Z")))
                .isEqualTo("audit-log-20261115-0905.csv");

        UUID id = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant at = Instant.parse("2026-11-15T09:05:00Z");

        AuditLogRepository.Row withSummary = new AuditLogRepository.Row(
                id, at, actor, "a@x.io", "Ada", "settings.update", "settings", "s1", "Label",
                JsonMapper.builder().build().readTree("{\"k\":1}"), "success", null, "10.0.0.1", "ua", "http");
        String line1 = AuditLogCsv.row(withSummary);
        assertThat(line1).contains("settings.update").contains("{\"\"k\"\":1}").endsWith("\r\n");

        AuditLogRepository.Row withoutSummary = new AuditLogRepository.Row(
                id, at, actor, "a@x.io", "Ada", "settings.update", "settings", "s1", "Label",
                null, "failed", "bad", null, null, "http");
        String line2 = AuditLogCsv.row(withoutSummary);
        assertThat(line2).contains("\"failed\",\"bad\"").endsWith("\r\n");
    }
}
