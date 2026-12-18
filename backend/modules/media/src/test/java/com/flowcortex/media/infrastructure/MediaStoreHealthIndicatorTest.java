package com.flowcortex.media.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.flowcortex.media.api.MediaCapability;
import com.flowcortex.media.application.MediaProperties;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

class MediaStoreHealthIndicatorTest {

    private static MediaProperties properties() {
        Map<String, Duration> maxRuntime = Arrays.stream(MediaCapability.values())
                .collect(Collectors.toMap(MediaCapability::value, c -> Duration.ofMinutes(5)));
        return new MediaProperties(true, Duration.ofMinutes(30), maxRuntime,
                Duration.ofMinutes(20), Duration.ofMinutes(2), Duration.ofMinutes(5),
                Duration.ofMinutes(10), Duration.ofMinutes(15), Duration.ofMinutes(15),
                new MediaProperties.Upload(1024L, 1024L, 1024L, List.of("mp4"), List.of("jpg"),
                        Duration.ofMinutes(15), new MediaProperties.Upload.ContentCheck(true)),
                new MediaProperties.S3("http://minio:9000", "http://localhost:9000", "us-east-1", true,
                        "uploads-bucket", "media-bucket", "key", "secret",
                        Duration.ofSeconds(5), Duration.ofSeconds(2), Duration.ofSeconds(10)));
    }

    @Test
    void reportsUpWithBucketDetailWhenHeadBucketSucceeds() {
        S3MediaStore store = mock(S3MediaStore.class);
        MediaStoreHealthIndicator indicator = new MediaStoreHealthIndicator(store, properties());

        Health health = indicator.health();

        verify(store).headBucket("media-bucket");
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("bucket", "media-bucket");
    }

    @Test
    void reportsDownWhenHeadBucketThrows() {
        S3MediaStore store = mock(S3MediaStore.class);
        doThrow(new IllegalStateException("unreachable")).when(store).headBucket("media-bucket");
        MediaStoreHealthIndicator indicator = new MediaStoreHealthIndicator(store, properties());

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
    }
}
