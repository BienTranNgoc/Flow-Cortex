package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The one builder of an image request from a config and the references read for it. */
class ImageGenRequestsTest {

    private static final ReferenceImage REFERENCE = new ReferenceImage(new byte[] {1}, "image/jpeg");

    private static ImageGenConfig config(String json) {
        return ImageGenConfig.parse(json).config();
    }

    @Test
    void theConfigAndTheReferencesBecomeOneRequestInOrder() {
        ReferenceImage second = new ReferenceImage(new byte[] {2}, "image/png");

        ImageRequest request = ImageGenRequests.of(config("{\"model\":\"nano-banana\",\"numImages\":2,"
                + "\"aspectRatio\":\"16:9\",\"outputFormat\":\"png\"}"), "a red fox", List.of(REFERENCE, second));

        assertThat(request.prompt()).isEqualTo("a red fox");
        assertThat(request.count()).isEqualTo(2);
        assertThat(request.aspectRatio()).isEqualTo("16:9");
        assertThat(request.outputFormat()).isEqualTo("png");
        assertThat(request.referenceImages()).containsExactly(REFERENCE, second);
    }

    @Test
    void theIdeogramOptionsReachTheRequestUnchanged() {
        ImageGenConfig config = config("{\"model\":\"ideogram-v3-quality\",\"numImages\":2,\"seed\":7,"
                + "\"style\":\"photoreal\",\"magicPrompt\":\"OFF\",\"negativePrompt\":\"blur\",\"imageWeight\":40,"
                + "\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"image\",\"inputKey\":\"a\"}]}");

        ImageRequest request = ImageGenRequests.of(config, "p", List.of(REFERENCE));

        assertThat(request.count()).isEqualTo(2);
        assertThat(request.seed()).isEqualTo(7L);
        assertThat(request.style()).isEqualTo("photoreal");
        assertThat(request.magicPrompt()).isEqualTo("OFF");
        assertThat(request.negativePrompt()).isEqualTo("blur");
        assertThat(request.imageWeight()).isEqualTo(40);
        assertThat(ImageGenRequests.refusal(config.facts(), request)).isEmpty();
    }

    @Test
    void theEffectiveCountIsTheConfigsThenTheModelsDefaultAndOneForAModelWithoutACount() {
        assertThat(count("{\"model\":\"nano-banana\",\"numImages\":3}")).isEqualTo(3);
        assertThat(count("{\"model\":\"nano-banana\"}")).isEqualTo(1);
        assertThat(count("{\"model\":\"imagen-4\"}")).isEqualTo(1);
        assertThat(count("{\"model\":\"ideogram-v3-turbo\",\"numImages\":4}")).isEqualTo(4);
        assertThat(count("{\"model\":\"nano-banana-pro\"}")).isEqualTo(1);
        assertThat(count("{\"model\":\"nano-banana-2-lite\"}")).isEqualTo(1);
    }

    @Test
    void theRequestCheckNamesTheFirstParameterTheModelRefusesWhenTheReferenceCountChanged() {
        ImageGenConfig auto = config("{\"model\":\"nano-banana\",\"aspectRatio\":\"auto\","
                + "\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"image\",\"inputKey\":\"a\"}]}");

        assertThat(ImageGenRequests.refusal(auto.facts(), ImageGenRequests.of(auto, "p", List.of(REFERENCE))))
                .isEmpty();
        assertThat(ImageGenRequests.refusal(auto.facts(), ImageGenRequests.of(auto, "p", List.of())))
                .contains("aspectRatio");
    }

    private static int count(String json) {
        ImageGenConfig config = config(json);
        return ImageGenRequests.effectiveCount(config, config.facts());
    }
}
