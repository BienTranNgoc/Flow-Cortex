package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.StoredAttachment;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.support.config.SupportLifecycleSettings;
import com.flowcortex.support.request.RetentionRepository.ClosedRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

class SupportRetentionJobTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final RetentionRepository repository = mock(RetentionRepository.class);
    private final Settings settings = mock(Settings.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final SupportRetentionJob job = new SupportRetentionJob(repository, settings, events,
            mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(6));

    @Test
    void nameAndInterval() {
        assertThat(job.name()).isEqualTo("support.request-retention");
        assertThat(job.interval()).isEqualTo(Duration.ofHours(6));
    }

    @Test
    void disabledRetentionSkipsImmediately() {
        when(settings.get(SupportLifecycleSettings.RETENTION_ENABLED))
                .thenReturn(new SettingRead<>(false, false, SettingSource.STORED));

        job.run();

        verifyNoInteractions(repository, events);
    }

    @Test
    void emptyBatchStopsWithoutDeletes() {
        when(settings.get(SupportLifecycleSettings.RETENTION_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.STORED));
        when(settings.get(SupportLifecycleSettings.RETENTION_CLOSED_REQUEST_MONTHS))
                .thenReturn(new SettingRead<>(24, 24, SettingSource.STORED));
        when(repository.lockClosedBefore(any(), anyInt())).thenReturn(List.of());

        job.run();

        verify(repository, times(1)).lockClosedBefore(any(), anyInt());
        verifyNoInteractions(events);
    }

    @Test
    void purgesBatchAndPublishesReleaseOnlyForRequestsWithAttachments() {
        when(settings.get(SupportLifecycleSettings.RETENTION_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.STORED));
        when(settings.get(SupportLifecycleSettings.RETENTION_CLOSED_REQUEST_MONTHS))
                .thenReturn(new SettingRead<>(12, 12, SettingSource.STORED));

        ClosedRequest withImages = new ClosedRequest(UUID.randomUUID(), 10L);
        ClosedRequest withoutImages = new ClosedRequest(UUID.randomUUID(), 11L);
        List<StoredAttachment> images = List.of(new StoredAttachment("b", "k1", "image/png", 100L));

        when(repository.lockClosedBefore(any(), anyInt())).thenReturn(List.of(withImages, withoutImages));
        when(repository.attachmentsOf(List.of(withImages.id(), withoutImages.id())))
                .thenReturn(Map.of(withImages.id(), images));

        job.run();

        verify(repository).deleteRequests(List.of(withImages.id(), withoutImages.id()));
        ArgumentCaptor<SupportAttachmentsReleaseRequested> captor = ArgumentCaptor
                .forClass(SupportAttachmentsReleaseRequested.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().requestNumber()).isEqualTo(10L);
        assertThat(captor.getValue().attachments()).isEqualTo(images);
    }

    @Test
    void loopsUpToMaxBatchesWhenEachBatchIsFull() {
        when(settings.get(SupportLifecycleSettings.RETENTION_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.STORED));
        when(settings.get(SupportLifecycleSettings.RETENTION_CLOSED_REQUEST_MONTHS))
                .thenReturn(new SettingRead<>(12, 12, SettingSource.STORED));

        List<ClosedRequest> fullBatch = IntStream.range(0, SupportRetentionJob.BATCH_SIZE)
                .mapToObj(i -> new ClosedRequest(UUID.randomUUID(), i + 1L))
                .toList();
        when(repository.lockClosedBefore(any(), anyInt())).thenReturn(fullBatch);
        when(repository.attachmentsOf(any())).thenReturn(Map.of());

        job.run();

        verify(repository, times(SupportRetentionJob.MAX_BATCHES)).lockClosedBefore(any(), anyInt());
        verify(repository, times(SupportRetentionJob.MAX_BATCHES)).deleteRequests(any());
    }
}
