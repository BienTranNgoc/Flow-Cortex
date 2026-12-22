package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.provider.ProviderInput;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProviderInputResolverTest {

    private final ProviderInputResolver resolver = new ProviderInputResolver(new ObjectMapper());
    private final UUID runId = UUID.randomUUID();

    @Test
    void returnsEmptyWhenNotBindingRunInputsAndNotLipsync() {
        StepContext ctx = context(null, null, null);
        assertThat(resolver.resolve("generate_script", false, ctx, Map.of(), Map.of())).isEmpty();
    }

    @Test
    void resolvesDefaultStoredInputsForStoryboardAndOtherCapabilities() {
        assertThat(resolver.resolve("generate_script", true, context(null, null, null), Map.of(), Map.of())).isEmpty();
        assertThat(resolver.resolve("generate_script", true, context(null, null, "  "), Map.of(), Map.of())).isEmpty();
        assertThat(resolver.resolve("generate_script", true, context(null, null, "[]"), Map.of(), Map.of())).isEmpty();

        String stored = "["
                + item("other", "b", "runs/" + runId + "/inputs/o.png") + ","
                + item("image_1", "b", "runs/" + runId + "/inputs/1.png") + ","
                + item("image_2", "b", "runs/" + runId + "/inputs/2.png") + ","
                + item("background", "b", "runs/" + runId + "/inputs/bg.png") + ","
                + item("image_3", "b", "runs/" + runId + "/inputs/3.png") + ","
                + item("image_4", "b", "runs/" + runId + "/inputs/4.png") + "]";

        List<ProviderInput> storyboard = resolver.resolve("generate_storyboard", true,
                context(null, null, stored), Map.of(), Map.of());
        assertThat(storyboard).extracting(ProviderInput::key)
                .containsExactly("image_1", "image_2", "background", "image_3");

        List<ProviderInput> firstOnly = resolver.resolve("generate_script", true,
                context("  ", null, stored), Map.of(), Map.of());
        assertThat(firstOnly).extracting(ProviderInput::key).containsExactly("other");

        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context(null, null, "{not-array}"), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo("contract_violation"));
    }

    @Test
    void rejectsInvalidConfigJson() {
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{broken", null, "[]"), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("valid JSON");
    }

    @Test
    void resolvesSingleReferenceAndRejectsInvalidOrMissing() {
        String stored = "[" + item("hero", "b", "runs/" + runId + "/inputs/hero.png") + ","
                + item("outside", "b", "runs/" + UUID.randomUUID() + "/inputs/x.png") + ","
                + item("blankBucket", " ", "runs/" + runId + "/inputs/y.png") + "]";

        List<ProviderInput> resolved = resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"hero\"}", null, stored), Map.of(), Map.of());
        assertThat(resolved).containsExactly(new ProviderInput("hero", "b", "runs/" + runId + "/inputs/hero.png"));

        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"\"}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":123}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"outside\"}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"blankBucket\"}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"hero\"}", null, null), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("generate_script", true,
                context("{\"referenceImage\":\"hero\"}", null, "{bad"), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
    }

    @Test
    void resolvesMultipleReferencesAllWithAndWithoutFirstFrameAndLimits() {
        String stored = "["
                + item("k1", "b", "runs/" + runId + "/a/1.png") + ","
                + item("k2", "b", "runs/" + runId + "/a/2.png") + ","
                + item("k3", "b", "runs/" + runId + "/a/3.png") + ","
                + item("k4", "b", "runs/" + runId + "/a/4.png") + ","
                + item("k5", "b", "runs/" + runId + "/a/5.png") + ","
                + item("k6", "b", "runs/" + runId + "/a/6.png") + "]";
        String config = "{\"referenceImages\":\"all\"}";

        assertThat(resolver.resolve("generate_keyframe", true, context(config, null, stored), null, Map.of()))
                .extracting(ProviderInput::key).containsExactly("k1", "k2", "k3", "k4", "k5");

        assertThat(resolver.resolve("generate_video", true, context(config, null, stored),
                Map.of("firstFrameKey", "k5"), Map.of()))
                .extracting(ProviderInput::key).containsExactly("k5", "k1", "k2", "k3");

        assertThat(resolver.resolve("other_cap", true, context(config, null, stored),
                Map.of("firstFrameKey", " "), Map.of()))
                .extracting(ProviderInput::key).containsExactly("k1", "k2", "k3");

        assertThatThrownBy(() -> resolver.resolve("generate_video", true, context(config, null, stored),
                Map.of("firstFrameKey", "missing"), Map.of()))
                .isInstanceOf(StepFailedException.class);

        assertThatThrownBy(() -> resolver.resolve("generate_video", true, context(config, null, "[]"),
                Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
    }

    @Test
    void resolvesMultipleReferencesArrayAndRejectsBadEntriesOrCounts() {
        String stored = "["
                + item("k1", "b", "runs/" + runId + "/1.png") + ","
                + item("k2", "b", "runs/" + runId + "/2.png") + "]";

        List<ProviderInput> resolved = resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[\"k2\",\"k1\"]}", null, stored), Map.of(), Map.of());
        assertThat(resolved).extracting(ProviderInput::key).containsExactly("k2", "k1");

        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[\"\"]}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[1]}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[\"nope\"]}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[]}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":[\"k1\",\"k2\",\"k3\",\"k4\"]}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
        assertThatThrownBy(() -> resolver.resolve("other_cap", true,
                context("{\"referenceImages\":\"some\"}", null, stored), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class);
    }

    @Test
    void resolvesLipsyncFromStoredInputOrInputArrayOrRawMap() {
        String pair = "["
                + item("video", "b", "runs/" + runId + "/v.mp4") + ","
                + item("audio", "b", "runs/" + runId + "/a.mp3") + "]";

        assertThat(resolver.resolve("lipsync_video", false, context(null, null, pair), Map.of(), Map.of()))
                .extracting(ProviderInput::key).containsExactly("video", "audio");

        assertThat(resolver.resolve("lipsync_video", false, context(null, pair, "{not-array}"), Map.of(), Map.of()))
                .extracting(ProviderInput::key).containsExactly("video", "audio");

        assertThat(resolver.resolve("lipsync_video", false, context(null, pair, "{broken"), Map.of(), Map.of()))
                .extracting(ProviderInput::key).containsExactly("video", "audio");

        Map<String, Object> rawInput = Map.of(
                "video", Map.of("bucket", "b", "objectKey", "runs/" + runId + "/v.mp4"),
                "audio", Map.of("bucket", "b", "objectKey", "runs/" + runId + "/a.mp3"));
        assertThat(resolver.resolve("lipsync_video", false, context(null, "{}", null), Map.of(), rawInput))
                .extracting(ProviderInput::key).containsExactly("video", "audio");
    }

    @Test
    void rejectsInvalidLipsyncInputs() {
        String missingAudio = "[" + item("video", "b", "runs/" + runId + "/v.mp4") + "]";
        assertThatThrownBy(() -> resolver.resolve("lipsync_video", false,
                context(null, null, missingAudio), Map.of(), Map.of()))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("'audio'");

        Map<String, Object> missingRef = Map.of("video", "not-a-map");
        assertThatThrownBy(() -> resolver.resolve("lipsync_video", false,
                context(null, null, null), Map.of(), missingRef))
                .isInstanceOf(StepFailedException.class);

        Map<String, Object> blankBucket = new HashMap<>();
        blankBucket.put("video", Map.of("bucket", " ", "objectKey", "runs/" + runId + "/v.mp4"));
        blankBucket.put("audio", Map.of("bucket", "b", "objectKey", "runs/" + runId + "/a.mp3"));
        assertThatThrownBy(() -> resolver.resolve("lipsync_video", false,
                context(null, null, null), Map.of(), blankBucket))
                .isInstanceOf(StepFailedException.class);

        Map<String, Object> outOfScope = Map.of(
                "video", Map.of("bucket", "b", "objectKey", "runs/" + UUID.randomUUID() + "/v.mp4"),
                "audio", Map.of("bucket", "b", "objectKey", "runs/" + runId + "/a.mp3"));
        assertThatThrownBy(() -> resolver.resolve("lipsync_video", false,
                context(null, null, null), Map.of(), outOfScope))
                .isInstanceOf(StepFailedException.class);
    }

    private StepContext context(String config, String input, String storedInput) {
        return new StepContext(runId, UUID.randomUUID(), 1, "provider", (short) 1, input, config, storedInput);
    }

    private static String item(String key, String bucket, String objectKey) {
        return "{\"key\":\"" + key + "\",\"bucket\":\"" + bucket + "\",\"objectKey\":\"" + objectKey + "\"}";
    }
}
