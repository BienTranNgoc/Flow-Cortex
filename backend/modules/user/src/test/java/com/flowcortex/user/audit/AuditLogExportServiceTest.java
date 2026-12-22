package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.application.UserCsv;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class AuditLogExportServiceTest {

    private static final UUID CALLER = UUID.randomUUID();

    private final AuditLogRepository repository = mock(AuditLogRepository.class);
    private final AuditReadRecorder recorder = mock(AuditReadRecorder.class);
    private final AuditLogExportProperties properties = new AuditLogExportProperties(10);
    private final AuditLogExportService service = new AuditLogExportService(repository, recorder, properties);

    @Test
    void refusesWhenCountExceedsConfiguredLimit() {
        AuditLogFilter filter = AuditLogFilter.of(null, null, null, null, null, null, null, null);
        when(repository.count(filter)).thenReturn(11L);

        assertThatThrownBy(() -> service.export(CALLER, filter, "10.0.0.1", "ua"))
                .isInstanceOf(UnprocessableEntityException.class);
        verify(recorder, never()).recordOrRefuse(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void recordsReadAndStreamsBomHeaderAndRows() {
        AuditLogFilter filter = AuditLogFilter.of(null, null, null, null, null, null, null, null);
        when(repository.count(filter)).thenReturn(1L);
        AuditLogRepository.Row row = new AuditLogRepository.Row(
                UUID.randomUUID(), Instant.parse("2026-11-15T12:00:00Z"), CALLER,
                "a@x.io", "Ada", "settings.update", "settings", "s1", "Label",
                null, "success", null, "10.0.0.1", "ua", "http");
        doAnswer(inv -> {
            Consumer<AuditLogRepository.Row> sink = inv.getArgument(1);
            sink.accept(row);
            return null;
        }).when(repository).stream(eq(filter), any());

        byte[] bytes = service.export(CALLER, filter, "10.0.0.1", "ua");
        String csv = new String(bytes, StandardCharsets.UTF_8);

        verify(recorder).recordOrRefuse(eq(CALLER), eq(AuditLogExportService.ACTION),
                eq(AuditLogExportService.RESOURCE_TYPE), eq(null), eq(null), any(), eq("10.0.0.1"), eq("ua"));
        assertThat(csv).startsWith(UserCsv.BOM + AuditLogCsv.header()).contains("settings.update");
    }
}
