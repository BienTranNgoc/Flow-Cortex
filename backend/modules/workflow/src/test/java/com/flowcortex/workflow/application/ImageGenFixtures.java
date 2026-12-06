package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.dub;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;

/** Ports, bytes and contexts shared by the {@code image.gen} executor tests. */
final class ImageGenFixtures {

    static final String MEDIA_BUCKET = "flowcortex-media";
    static final byte[] JPEG = Arrays.copyOf(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}, 64);
    static final byte[] PNG = Arrays.copyOf(
            new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 64);
    static final byte[] PDF = "%PDF-1.7 not an image".getBytes(StandardCharsets.UTF_8);
    private static final Map<String, String> PROVIDERS = Map.of("nano-banana", "fal", "imagen-4", "fal",
            "nano-banana-pro", "gemini-image", "ideogram-v3-quality", "ideogram", "ideogram-v3-default", "ideogram");

    final ImageGeneration images = mock(ImageGeneration.class);
    final MediaJobs media = mock(MediaJobs.class);
    final UUID runId = UUID.randomUUID();
    final List<ImageRequest> requests = new ArrayList<>();

    @SuppressWarnings("unchecked")
    final ObjectProvider<StepExecutor> others = mock(ObjectProvider.class);

    ImageGenFixtures() {
        when(images.worstCase()).thenReturn(Duration.ofSeconds(600));
        when(images.providerOf(anyString())).thenAnswer(call -> Optional.ofNullable(PROVIDERS.get(call.getArgument(0))));
        when(media.isEnabled()).thenReturn(true);
        when(others.stream()).thenAnswer(call -> Stream.<StepExecutor>empty());
        when(media.putStepOutput(any(), anyInt(), anyInt(), anyString(), anyString(), any())).thenAnswer(call -> {
            byte[] bytes = call.getArgument(5);
            return new MediaOutput(call.getArgument(3), MEDIA_BUCKET,
                    "runs/" + call.getArgument(0) + "/steps/" + call.<Integer>getArgument(1) + "/attempts/"
                            + call.<Integer>getArgument(2) + "/" + call.getArgument(3),
                    call.getArgument(4), (long) bytes.length, null);
        });
    }

    ImageGenStepExecutor executor() {
        return executor(41943040L);
    }

    ImageGenStepExecutor executor(long maxReferenceBytes) {
        return new ImageGenStepExecutor(images, media, new ImageGenProperties(maxReferenceBytes), dub(), others);
    }

    /** The port answers {@code outcome} to any call and keeps the requests it saw. */
    void answers(ImageOutcome outcome) {
        when(images.generate(anyString(), any())).thenAnswer(call -> {
            requests.add(call.getArgument(1));
            return outcome;
        });
    }

    static ImageOutcome.Generated generated(byte[]... images) {
        return new ImageOutcome.Generated(Stream.of(images).map(bytes -> new GeneratedImage(bytes, "image/x")).toList());
    }

    StepContext context(String config, String input, String storedInput) {
        return new StepContext(runId, UUID.randomUUID(), 3, "image.gen", (short) 1, input, config, storedInput);
    }

    StepContext context(String config, String input) {
        return context(config, input, null);
    }

    /** A stored input naming {@code objectKey} in {@code bucket}, as the engine builds it for one outputInputs entry. */
    static String stored(String bucket, String objectKey) {
        return "[{\"key\":\"ref\",\"bucket\":\"" + bucket + "\",\"objectKey\":\"" + objectKey + "\"}]";
    }

    String runKey(String name) {
        return "runs/" + runId + "/steps/2/attempts/1/" + name;
    }

    /** The media bucket serves {@code bytes} for {@code key}. */
    void serves(String key, byte[] bytes) {
        when(media.openDownloadable(eq(MEDIA_BUCKET), eq(key))).thenAnswer(call -> new ByteArrayInputStream(bytes));
    }

    static String oneReference(String extra) {
        return "{\"model\":\"nano-banana\"," + extra + "\"outputInputs\":[{\"stepOrder\":2,"
                + "\"outputName\":\"image-1.jpg\",\"inputKey\":\"ref\"}]}";
    }

    ImageRequest lastRequest() {
        return requests.getLast();
    }
}
