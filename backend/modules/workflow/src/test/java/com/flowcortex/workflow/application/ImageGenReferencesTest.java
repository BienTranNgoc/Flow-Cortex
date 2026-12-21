package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import com.flowcortex.media.api.MediaJobs;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ImageGenReferencesTest {

    private static final class NoSuchKeyException extends RuntimeException {
    }

    private MediaJobs media;
    private ImageGenReferences references;
    private UUID runId;

    @BeforeEach
    void setUp() {
        media = mock(MediaJobs.class);
        references = new ImageGenReferences(media);
        runId = UUID.randomUUID();
    }

    @Test
    void returnsEmptyForNullOrBlankStoredInputAndLoadsValidImages() {
        assertThat(references.read(runId, null, 1024L)).isEmpty();
        assertThat(references.read(runId, "   ", 1024L)).isEmpty();

        String k1 = "runs/" + runId + "/steps/1/a.png";
        String k2 = "runs/" + runId + "/steps/1/b.jpg";
        when(media.openDownloadable("b", k1)).thenReturn(new ByteArrayInputStream(ImageGenFixtures.PNG));
        when(media.openDownloadable("b", k2)).thenReturn(new ByteArrayInputStream(ImageGenFixtures.JPEG));

        String stored = "[{\"key\":\"r1\",\"bucket\":\"b\",\"objectKey\":\"" + k1 + "\"},"
                + "{\"key\":\"r2\",\"bucket\":\"b\",\"objectKey\":\"" + k2 + "\"}]";
        List<ReferenceImage> result = references.read(runId, stored, 1024L);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).mediaType()).isEqualTo("image/png");
        assertThat(result.get(1).mediaType()).isEqualTo("image/jpeg");
    }

    @Test
    void rejectsBadJsonOutOfRunScopeOversizedAndNonImageBytes() {
        assertThatThrownBy(() -> references.read(runId, "{broken", 1024L))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("input_rejected"));

        String foreign = "[{\"key\":\"r\",\"bucket\":\"b\",\"objectKey\":\"runs/" + UUID.randomUUID() + "/a.png\"}]";
        assertThatThrownBy(() -> references.read(runId, foreign, 1024L))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("input_rejected"));

        String key = "runs/" + runId + "/a.png";
        String stored = "[{\"key\":\"r\",\"bucket\":\"b\",\"objectKey\":\"" + key + "\"}]";

        when(media.openDownloadable("b", key)).thenReturn(new ByteArrayInputStream(ImageGenFixtures.PNG));
        assertThatThrownBy(() -> references.read(runId, stored, 10L))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("input_rejected"));

        when(media.openDownloadable("b", key)).thenReturn(new ByteArrayInputStream(ImageGenFixtures.PDF));
        assertThatThrownBy(() -> references.read(runId, stored, 1024L))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("input_rejected"));

        when(media.openDownloadable("b", key))
                .thenReturn(new ByteArrayInputStream(new byte[ImageBytes.MAX_BYTES + 1]));
        assertThatThrownBy(() -> references.read(runId, stored, ImageBytes.MAX_BYTES * 2L))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("input_rejected"));
    }
}
