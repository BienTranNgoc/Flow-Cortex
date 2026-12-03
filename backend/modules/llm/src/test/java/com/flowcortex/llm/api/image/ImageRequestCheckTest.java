package com.flowcortex.llm.api.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageRequest.ReferenceImage;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ImageRequestCheckTest {

    private static ImageModelFacts facts(String modelKey) {
        return ImageModelFacts.all().get(modelKey);
    }

    private static ImageRequest request(String aspectRatio, Integer count, String outputFormat, int references,
                                        Long seed, String style, String magicPrompt) {
        List<ReferenceImage> images = Collections.nCopies(references, new ReferenceImage(new byte[] {1}, "image/png"));
        return new ImageRequest("a red cup", aspectRatio, count, outputFormat, images, seed, style, magicPrompt, null,
                null);
    }

    private static ImageRequest withAspect(String aspectRatio, int references) {
        return request(aspectRatio, null, null, references, null, null, null);
    }

    private static ImageRequest remix(String negativePrompt, Integer imageWeight, int references) {
        List<ReferenceImage> images = Collections.nCopies(references, new ReferenceImage(new byte[] {1}, "image/png"));
        return new ImageRequest("a red cup", null, null, null, images, null, null, null, negativePrompt, imageWeight);
    }

    private static Optional<String> check(String modelKey, ImageRequest request) {
        return ImageRequestCheck.check(facts(modelKey), request);
    }

    @Test
    void aPromptAloneIsAcceptedByEveryModel() {
        assertThat(ImageModelFacts.all()).hasSize(6);
        for (String key : ImageModelFacts.all().keySet()) {
            assertThat(check(key, withAspect(null, 0))).as(key).isEmpty();
        }
    }

    @Test
    void referenceImagesToATextOnlyModelNameReferenceImages() {
        assertThat(check("imagen-4", withAspect(null, 1))).contains("referenceImages");
    }

    @Test
    void aCountOnASingleImageModelNamesCountEvenForOne() {
        assertThat(check("nano-banana-pro", request(null, 2, null, 0, null, null, null))).contains("count");
        assertThat(check("nano-banana-2", request(null, 1, null, 0, null, null, null))).contains("count");
    }

    @Test
    void aCountAboveTheModelsMaximumOrBelowOneNamesCount() {
        assertThat(check("nano-banana", request(null, 5, null, 0, null, null, null))).contains("count");
        assertThat(check("nano-banana", request(null, 0, null, 0, null, null, null))).contains("count");
        assertThat(check("nano-banana", request(null, 4, null, 0, null, null, null))).isEmpty();
    }

    @Test
    void autoAspectWithoutAReferenceNamesAspectRatioButWithOneIsAccepted() {
        assertThat(check("nano-banana", withAspect("auto", 0))).contains("aspectRatio");
        assertThat(check("nano-banana", withAspect("auto", 1))).isEmpty();
    }

    @Test
    void anAspectOutsideTheModelsValuesNamesAspectRatio() {
        assertThat(check("imagen-4", withAspect("21:9", 0))).contains("aspectRatio");
        assertThat(check("nano-banana-pro", withAspect("auto", 1))).contains("aspectRatio");
        assertThat(check("nano-banana-2", withAspect("8:1", 0))).isEmpty();
        assertThat(check("nano-banana-2-lite", withAspect("8:1", 0))).contains("aspectRatio");
    }

    @Test
    void moreReferencesThanTheCapNamesReferenceImages() {
        assertThat(check("nano-banana", withAspect(null, 11))).contains("referenceImages");
        assertThat(check("nano-banana", withAspect(null, 10))).isEmpty();
        assertThat(check("nano-banana-pro", withAspect(null, 15))).contains("referenceImages");
        assertThat(check("ideogram", withAspect(null, 2))).contains("referenceImages");
        assertThat(check("ideogram", withAspect(null, 1))).isEmpty();
    }

    @Test
    void anIdeogramStyleOutsideItsValuesNamesStyle() {
        assertThat(check("ideogram", request(null, null, null, 0, null, "oil-paint", null))).contains("style");
        assertThat(check("ideogram", request(null, null, null, 0, null, "vector", null))).isEmpty();
    }

    @Test
    void aStyleOrMagicPromptOnAModelWithoutThemNamesThatParameter() {
        assertThat(check("nano-banana", request(null, null, null, 0, null, "vector", null))).contains("style");
        assertThat(check("imagen-4", request(null, null, null, 0, null, null, "ON"))).contains("magicPrompt");
        assertThat(check("ideogram", request(null, null, null, 0, null, null, "MAYBE"))).contains("magicPrompt");
        assertThat(check("ideogram", request(null, null, null, 0, null, null, "OFF"))).isEmpty();
    }

    @Test
    void aSeedIsAcceptedOnlyWhereTheModelTakesOne() {
        assertThat(check("ideogram", request(null, null, null, 0, 42L, null, null))).isEmpty();
        assertThat(check("nano-banana", request(null, null, null, 0, 42L, null, null))).contains("seed");
    }

    @Test
    void anOutputFormatIsAcceptedOnlyForNanoBananaAndOnlyForItsValues() {
        assertThat(check("nano-banana", request(null, null, "png", 0, null, null, null))).isEmpty();
        assertThat(check("nano-banana", request(null, null, "webp", 0, null, null, null))).contains("outputFormat");
        assertThat(check("imagen-4", request(null, null, "png", 0, null, null, null))).contains("outputFormat");
    }

    @Test
    void aBlankStringIsNotProvided() {
        assertThat(check("imagen-4", request(" ", null, " ", 0, null, "", null))).isEmpty();
    }

    @Test
    void aNegativePromptIsAcceptedOnlyByIdeogram() {
        assertThat(check("ideogram", remix("blur", null, 0))).isEmpty();
        assertThat(check("nano-banana", remix("blur", null, 0))).contains("negativePrompt");
        assertThat(check("imagen-4", remix("blur", null, 0))).contains("negativePrompt");
        assertThat(check("nano-banana-pro", remix("blur", null, 0))).contains("negativePrompt");
        assertThat(check("imagen-4", remix(" ", null, 0))).isEmpty();
    }

    @Test
    void anImageWeightOnAModelWithoutOneNamesImageWeight() {
        assertThat(check("nano-banana", remix(null, 50, 1))).contains("imageWeight");
        assertThat(check("nano-banana-2", remix(null, 50, 1))).contains("imageWeight");
    }

    @Test
    void anImageWeightOutsideOneToHundredNamesImageWeight() {
        assertThat(check("ideogram", remix(null, 0, 1))).contains("imageWeight");
        assertThat(check("ideogram", remix(null, 101, 1))).contains("imageWeight");
        assertThat(check("ideogram", remix(null, -5, 1))).contains("imageWeight");
        assertThat(check("ideogram", remix(null, 1, 1))).isEmpty();
        assertThat(check("ideogram", remix(null, 100, 1))).isEmpty();
    }

    @Test
    void anImageWeightWithoutAReferenceImageNamesImageWeight() {
        assertThat(check("ideogram", remix(null, 50, 0))).contains("imageWeight");
        assertThat(check("ideogram", remix(null, 50, 1))).isEmpty();
    }
}
