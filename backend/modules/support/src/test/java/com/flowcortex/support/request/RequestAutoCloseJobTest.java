package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.support.config.SupportLifecycleSettings;
import com.flowcortex.support.request.RequestRepository.RequestRow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestAutoCloseJobTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final RequestRepository requests = mock(RequestRepository.class);
    private final RequestService service = mock(RequestService.class);
    private final IdempotencyGuard idempotency = mock(IdempotencyGuard.class);
    private final Settings settings = mock(Settings.class);
    private final RequestAutoCloseJob job = new RequestAutoCloseJob(requests, service, idempotency, settings,
            Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(1));

    @Test
    void nameAndInterval() {
        assertThat(job.name()).isEqualTo("support.request-auto-close");
        assertThat(job.interval()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void disabledAutoCloseStillPurgesExpiredIdempotencyKeys() {
        when(settings.get(SupportLifecycleSettings.AUTO_CLOSE_ENABLED))
                .thenReturn(new SettingRead<>(false, false, SettingSource.STORED));
        when(idempotency.purgeOlderThan(NOW.minus(IdempotencyGuard.WINDOW))).thenReturn(5);

        job.run();

        verifyNoInteractions(requests, service);
        verify(idempotency).purgeOlderThan(NOW.minus(IdempotencyGuard.WINDOW));
    }

    @Test
    void enabledAutoCloseProcessesSeenResolutionsAndPurgesIdempotencyKeys() {
        when(settings.get(SupportLifecycleSettings.AUTO_CLOSE_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.STORED));
        when(settings.get(SupportLifecycleSettings.AUTO_CLOSE_RESOLVED_DAYS))
                .thenReturn(new SettingRead<>(7, 7, SettingSource.STORED));

        Instant cutoff = NOW.minus(Duration.ofDays(7));
        RequestRow closedRow = row(1L);
        RequestRow racedRow = row(2L);
        when(requests.seenResolutionsBefore(cutoff, RequestAutoCloseJob.BATCH)).thenReturn(List.of(closedRow, racedRow));
        when(service.autoClose(closedRow, cutoff)).thenReturn(true);
        when(service.autoClose(racedRow, cutoff)).thenReturn(false);

        job.run();

        verify(service).autoClose(closedRow, cutoff);
        verify(service).autoClose(racedRow, cutoff);
        verify(idempotency).purgeOlderThan(NOW.minus(IdempotencyGuard.WINDOW));
    }

    private static RequestRow row(long number) {
        return new RequestRow(UUID.randomUUID(), number, UUID.randomUUID(), "other", "Subject", RequestStatus.RESOLVED,
                null, false, false, NOW, NOW, NOW.minus(Duration.ofDays(8)), null, NOW, null, "vi");
    }
}
