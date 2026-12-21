package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.application.HumanSteps;
import com.flowcortex.workflow.domain.RunStep;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdVideoStepConfigSupportTest {

    @Test
    void normalizeOptionalAndProductJsonAndAssetFilter() {
        assertThat(AdVideoStepConfigSupport.normalizeOptional(null)).isNull();
        assertThat(AdVideoStepConfigSupport.normalizeOptional("   ")).isNull();
        assertThat(AdVideoStepConfigSupport.normalizeOptional("  hello  ")).isEqualTo("hello");

        String filtered = AdVideoStepConfigSupport.productAssetJson(List.of(
                new MediaJobInput(null, "b", "k0"),
                new MediaJobInput("mc", "b", "k1"),
                new MediaJobInput("image_1", "b", "k2")));
        assertThat(filtered).contains("image_1").doesNotContain("k1").doesNotContain("k0");

        AdVideoDraft full = new AdVideoDraft("Cup", "Nice cup", "Buy", "$9", "20% off", "9:16",
                "mc-v1", "female", "mc-nu-tre", "bg-warm-wood", "warm light", "voiceover", false);
        String fullJson = AdVideoStepConfigSupport.productJson(full);
        assertThat(fullJson).contains("Buy", "$9", "20% off", "mc-v1", "bg-warm-wood", "warm light");

        AdVideoDraft minimal = new AdVideoDraft("Cup", "Nice cup", null, null, null, "9:16",
                null, null, null, null, null, null, false);
        String minJson = AdVideoStepConfigSupport.productJson(minimal);
        assertThat(minJson).contains("Cup").doesNotContain("cta", "price", "promotion", "templateId");
    }

    @Test
    void enrichStepConfigHandlesSpeechStoryboardKeyframeAndMalformedJson() {
        AdVideoDraft musicOnly = new AdVideoDraft("Cup", "Desc", null, null, null, "9:16",
                "showroom-v1", null, null, null, null, "music_only", false);
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_speech", null, musicOnly))
                .contains("\"audioMode\":\"music_only\"");
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_speech", "  ", musicOnly))
                .contains("\"audioMode\":\"music_only\"");

        AdVideoDraft mcVoice = new AdVideoDraft("Cup", "Desc", null, null, null, "9:16",
                "mc-v1", "female", "mc-nu-tre", "bg-warm-wood", "soft", "music_only", false);
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_speech", "{}", mcVoice))
                .contains("\"voiceGender\":\"female\"", "\"templateId\":\"mc-v1\"")
                .doesNotContain("audioMode");
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_storyboard", "{}", mcVoice))
                .contains("\"templateId\":\"mc-v1\"", "\"scenePreset\":\"bg-warm-wood\"", "\"sceneNote\":\"soft\"");
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_keyframe", "{}", mcVoice))
                .contains("\"scenePreset\":\"bg-warm-wood\"", "\"sceneNote\":\"soft\"");

        AdVideoDraft plain = new AdVideoDraft("Cup", "Desc", null, null, null, "9:16",
                "showroom-v1", null, null, null, null, null, true);
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_storyboard", "{}", plain)).isEqualTo("{}");
        assertThat(AdVideoStepConfigSupport.enrichStepConfig("generate_keyframe", "{}", plain)).isEqualTo("{}");

        assertThatThrownBy(() -> AdVideoStepConfigSupport.enrichStepConfig(
                HumanSteps.APPROVAL_CHECKPOINT, "{bad", plain))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> AdVideoStepConfigSupport.enrichStepConfig("generate_speech", "{bad", mcVoice))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void mergeDefaultsPromptSuffixPredicatesAndJsonErrors() {
        assertThat(AdVideoStepConfigSupport.mergeKeyframePayloadDefaults("{}", null, null)).isEqualTo("{}");
        assertThat(AdVideoStepConfigSupport.mergeKeyframePayloadDefaults(null, "bg-1", null))
                .contains("\"scenePreset\":\"bg-1\"");
        assertThat(AdVideoStepConfigSupport.mergeKeyframePayloadDefaults("  ", null, "sunny"))
                .contains("\"sceneNote\":\"sunny\"");
        assertThat(AdVideoStepConfigSupport.mergePayloadDefaults("{}", Map.of())).isEqualTo("{}");
        assertThat(AdVideoStepConfigSupport.mergePayloadDefaults("{\"payloadDefaults\":{\"a\":1}}", Map.of("b", 2)))
                .contains("\"a\":1", "\"b\":2");
        assertThat(AdVideoStepConfigSupport.mergePayloadDefaults("{\"payloadDefaults\":\"scalar\"}", Map.of("b", 2)))
                .contains("\"b\":2");
        assertThatThrownBy(() -> AdVideoStepConfigSupport.mergePayloadDefaults("{bad", Map.of("b", 2)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(AdVideoStepConfigSupport.withPromptSuffix(null, "slow")).contains("\"promptSuffix\":\"slow\"");
        assertThat(AdVideoStepConfigSupport.withPromptSuffix("  ", "slow")).contains("\"promptSuffix\":\"slow\"");
        assertThatThrownBy(() -> AdVideoStepConfigSupport.withPromptSuffix("{bad", "slow"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig(null)).isFalse();
        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig("  ")).isFalse();
        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig("{bad")).isFalse();
        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig("{}")).isFalse();
        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig("{\"kind\":\"other\"}")).isFalse();
        assertThat(AdVideoStepConfigSupport.isKeyframeReviewConfig("{\"kind\":\"keyframe_review\"}")).isTrue();

        assertThat(AdVideoStepConfigSupport.namesReferenceImage(null)).isFalse();
        assertThat(AdVideoStepConfigSupport.namesReferenceImage("  ")).isFalse();
        assertThat(AdVideoStepConfigSupport.namesReferenceImage("{}")).isFalse();
        assertThat(AdVideoStepConfigSupport.namesReferenceImage("{\"referenceImage\":\"x\"}")).isTrue();
        assertThat(AdVideoStepConfigSupport.namesReferenceImage("{\"referenceImages\":[]}")).isTrue();
        assertThatThrownBy(() -> AdVideoStepConfigSupport.namesReferenceImage("{bad"))
                .isInstanceOf(IllegalStateException.class);

        RunStep blankOutputs = new RunStep(UUID.randomUUID(), UUID.randomUUID(), (short) 1, "echo");
        assertThat(AdVideoStepConfigSupport.parseStoredOutputs(blankOutputs)).isEmpty();
        blankOutputs.markRunning(Instant.now());
        blankOutputs.markCompleted(null, "{}", Instant.now(), "  ");
        assertThat(AdVideoStepConfigSupport.parseStoredOutputs(blankOutputs)).isEmpty();

        RunStep badOutputs = new RunStep(UUID.randomUUID(), UUID.randomUUID(), (short) 2, "echo");
        badOutputs.markRunning(Instant.now());
        badOutputs.markCompleted(null, "{}", Instant.now(), "{not-array");
        assertThatThrownBy(() -> AdVideoStepConfigSupport.parseStoredOutputs(badOutputs))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> AdVideoStepConfigSupport.json(new Object()))
                .isInstanceOf(IllegalStateException.class);
    }
}
