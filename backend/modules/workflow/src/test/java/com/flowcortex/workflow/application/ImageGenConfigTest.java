package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The save-time rule of an {@code image.gen} config: closed keys, then the pinned model's facts. */
class ImageGenConfigTest {

    private static final String ONE_REFERENCE = "\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"image\","
            + "\"inputKey\":\"ref\"}]";

    private static String references(int count) {
        return "\"outputInputs\":[" + IntStream.rangeClosed(1, count)
                .mapToObj(i -> "{\"stepOrder\":1,\"outputName\":\"image\",\"inputKey\":\"ref" + i + "\"}")
                .collect(Collectors.joining(",")) + "]";
    }

    static Stream<String> eightModels() {
        return ImageModelFacts.modelKeys().stream();
    }

    @ParameterizedTest
    @MethodSource("eightModels")
    void aConfigWithOnlyTheModelIsValidForEveryOfTheEightModels(String model) {
        ImageGenConfig.Result result = ImageGenConfig.parse("{\"model\":\"" + model + "\"}");

        assertThat(result.fault()).isNull();
        assertThat(result.config().model()).isEqualTo(model);
        assertThat(result.config().referenceCount()).isZero();
    }

    @ParameterizedTest
    @MethodSource("eightModels")
    void everyModelRefusesAnUnknownKeyAndATierAndAMissingModelTheSameWay(String model) {
        assertThat(ImageGenConfig.fault("{\"model\":\"" + model + "\",\"numVariants\":2}"))
                .isEqualTo("numVariants: UNKNOWN_KEY");
        assertThat(ImageGenConfig.fault("{\"model\":\"" + model + "\",\"tier\":\"cheap\"}"))
                .startsWith("tier: NOT_TAKEN");
    }

    @Test
    void aMissingOrNullOrUnknownModelIsRefusedNamingTheEightKeys() {
        assertThat(ImageGenConfig.fault("{}")).isEqualTo("model: REQUIRED");
        assertThat(ImageGenConfig.fault(null)).isEqualTo("model: REQUIRED");
        assertThat(ImageGenConfig.fault("{\"model\":null}")).isEqualTo("model: REQUIRED");
        assertThat(ImageGenConfig.fault("{\"model\":7}")).isEqualTo("model: WRONG_TYPE text");
        assertThat(ImageGenConfig.fault("{\"model\":\"dall-e\"}"))
                .startsWith("model: NOT_IN_LIST (").contains("imagen-4").contains("ideogram-v3-quality")
                .contains("nano-banana-2-lite").doesNotContain("dall-e");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram\"}")).startsWith("model: NOT_IN_LIST");
    }

    @Test
    void runInputIsRefusedInASavedWorkflowAndReadInARunTheServerMakes() {
        String config = "{\"model\":\"nano-banana-2-lite\",\"prompt\":\"a fox\",\"runInput\":[\"place\"]}";

        assertThat(ImageGenConfig.fault(config)).isEqualTo("runInput: UNKNOWN_KEY");
        assertThat(ImageGenConfig.parse(config).config().referenceCount()).isEqualTo(1);
    }

    @Test
    void aConfigThatIsNotAJsonObjectIsRefused() {
        assertThat(ImageGenConfig.fault("[1]")).isEqualTo("config: WRONG_TYPE a JSON object");
        assertThat(ImageGenConfig.fault("{not json")).isEqualTo("config: WRONG_TYPE a JSON object");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\"} x")).isNotNull();
    }

    @Test
    void aParameterTheModelDoesNotTakeIsNotTakenAndNeverEchoesTheValue() {
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\",\"seed\":5}")).startsWith("seed: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana-pro\",\"numImages\":2}"))
                .startsWith("numImages: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana-2\",\"outputFormat\":\"png\"}"))
                .startsWith("outputFormat: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\",\"style\":\"vector\"}"))
                .startsWith("style: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"magicPrompt\":\"ON\"}"))
                .startsWith("magicPrompt: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\",\"negativePrompt\":\"blur\"}"))
                .startsWith("negativePrompt: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"imageWeight\":50," + ONE_REFERENCE + "}"))
                .startsWith("imageWeight: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\",\"negativePrompt\":\"SECRET-FOX\"}"))
                .doesNotContain("SECRET-FOX");
    }

    @Test
    void aValueOutsideTheModelsRangeOrListIsOutOfRangeOrNotInList() {
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"numImages\":5}"))
                .isEqualTo("numImages: OUT_OF_RANGE 1 to 4");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"numImages\":0}"))
                .startsWith("numImages: OUT_OF_RANGE");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"numImages\":99999999999}"))
                .startsWith("numImages: OUT_OF_RANGE");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"aspectRatio\":\"7:3\"}"))
                .startsWith("aspectRatio: NOT_IN_LIST (").doesNotContain("7:3");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"outputFormat\":\"gif\"}"))
                .startsWith("outputFormat: NOT_IN_LIST (jpeg, png)");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"style\":\"oil\"}"))
                .startsWith("style: NOT_IN_LIST");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"magicPrompt\":\"MAYBE\"}"))
                .startsWith("magicPrompt: NOT_IN_LIST (AUTO, ON, OFF)");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"imageWeight\":101," + ONE_REFERENCE + "}"))
                .isEqualTo("imageWeight: OUT_OF_RANGE 1 to 100");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"seed\":2147483648}"))
                .isEqualTo("seed: OUT_OF_RANGE 0 to 2147483647");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"seed\":-1}"))
                .startsWith("seed: OUT_OF_RANGE");
    }

    @Test
    void aWrongTypedValueIsRefusedByItsKey() {
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"numImages\":\"2\"}"))
                .isEqualTo("numImages: WRONG_TYPE whole number");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"numImages\":1.5}"))
                .isEqualTo("numImages: WRONG_TYPE whole number");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"prompt\":3}")).isEqualTo("prompt: WRONG_TYPE text");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"seed\":\"1\"}"))
                .isEqualTo("seed: WRONG_TYPE whole number");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"outputInputs\":3}"))
                .isEqualTo("outputInputs: WRONG_TYPE list");
    }

    @Test
    void autoAspectNeedsAReferenceImage() {
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"aspectRatio\":\"auto\"}"))
                .startsWith("aspectRatio: REFERENCE_REQUIRED");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"aspectRatio\":\"auto\"," + ONE_REFERENCE + "}"))
                .isNull();
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\",\"aspectRatio\":\"auto\"}"))
                .startsWith("aspectRatio: NOT_IN_LIST");
    }

    @Test
    void anImageWeightNeedsAReferenceImage() {
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-quality\",\"imageWeight\":50}"))
                .startsWith("imageWeight: REFERENCE_REQUIRED");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-quality\",\"imageWeight\":50," + ONE_REFERENCE + "}"))
                .isNull();
    }

    @Test
    void referencesAreCappedPerModel() {
        assertThat(ImageGenConfig.fault("{\"model\":\"imagen-4\"," + ONE_REFERENCE + "}"))
                .startsWith("outputInputs: NOT_TAKEN");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\"," + references(10) + "}")).isNull();
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\"," + references(11) + "}"))
                .isEqualTo("outputInputs: TOO_MANY at most 10");
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana-pro\"," + references(14) + "}")).isNull();
        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana-pro\"," + references(15) + "}"))
                .isEqualTo("outputInputs: TOO_MANY at most 14");
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-default\"," + references(2) + "}"))
                .isEqualTo("outputInputs: TOO_MANY at most 1");
    }

    @Test
    void thePromptIsCappedAt2000ForTheCappedModelsAnd8000ForTheOthers() {
        String long2001 = "x".repeat(2001);
        for (String capped : new String[] {"nano-banana", "imagen-4", "ideogram-v3-turbo", "ideogram-v3-default",
                "ideogram-v3-quality", "flux-schnell"}) {
            assertThat(ImageGenConfig.fault("{\"model\":\"" + capped + "\",\"prompt\":\"" + "x".repeat(2000) + "\"}"))
                    .as(capped).isNull();
            assertThat(ImageGenConfig.fault("{\"model\":\"" + capped + "\",\"prompt\":\"" + long2001 + "\"}"))
                    .as(capped).isEqualTo("prompt: OUT_OF_RANGE at most 2000 characters");
        }
        for (String open : new String[] {"nano-banana-pro", "nano-banana-2", "nano-banana-2-lite"}) {
            assertThat(ImageGenConfig.fault("{\"model\":\"" + open + "\",\"prompt\":\"" + "x".repeat(8000) + "\"}"))
                    .as(open).isNull();
            assertThat(ImageGenConfig.fault("{\"model\":\"" + open + "\",\"prompt\":\"" + "x".repeat(8001) + "\"}"))
                    .as(open).isEqualTo("prompt: OUT_OF_RANGE at most 8000 characters");
        }
    }

    @Test
    void thePromptLengthCountsCodePointsNotUtf16Units() {
        String emoji2000 = "😀".repeat(2000);

        assertThat(ImageGenConfig.fault("{\"model\":\"nano-banana\",\"prompt\":\"" + emoji2000 + "\"}")).isNull();
    }

    @Test
    void theNegativePromptIsCappedAt2000() {
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"negativePrompt\":\"" + "x".repeat(2000)
                + "\"}")).isNull();
        assertThat(ImageGenConfig.fault("{\"model\":\"ideogram-v3-turbo\",\"negativePrompt\":\"" + "x".repeat(2001)
                + "\"}")).startsWith("negativePrompt: OUT_OF_RANGE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"model\":\"nano-banana\",\"numImages\":4,\"aspectRatio\":\"16:9\",\"outputFormat\":\"png\"}",
        "{\"model\":\"imagen-4\",\"numImages\":2,\"aspectRatio\":\"9:16\",\"prompt\":\"a red fox\"}",
        "{\"model\":\"nano-banana-pro\",\"aspectRatio\":\"21:9\"}",
        "{\"model\":\"nano-banana-2\",\"aspectRatio\":\"8:1\"}",
        "{\"model\":\"nano-banana-2-lite\",\"aspectRatio\":\"4:5\"}",
        "{\"model\":\"ideogram-v3-quality\",\"numImages\":2,\"seed\":7,\"style\":\"photoreal\","
                + "\"magicPrompt\":\"OFF\",\"negativePrompt\":\"blur\"}",
        "{\"model\":\"ideogram-v3-default\",\"seed\":0}",
        "{\"model\":\"nano-banana\",\"prompt\":\"   \"}"})
    void aValidConfigIsAccepted(String config) {
        assertThat(ImageGenConfig.fault(config)).isNull();
    }

    @Test
    void theParsedConfigCarriesEveryValue() {
        ImageGenConfig config = ImageGenConfig.parse("{\"model\":\"ideogram-v3-quality\",\"numImages\":2,\"seed\":7,"
                + "\"style\":\"photoreal\",\"magicPrompt\":\"OFF\",\"negativePrompt\":\"blur\",\"imageWeight\":30,"
                + ONE_REFERENCE + ",\"prompt\":\"a fox\"}").config();

        assertThat(config.numImages()).isEqualTo(2);
        assertThat(config.seed()).isEqualTo(7L);
        assertThat(config.style()).isEqualTo("photoreal");
        assertThat(config.magicPrompt()).isEqualTo("OFF");
        assertThat(config.negativePrompt()).isEqualTo("blur");
        assertThat(config.imageWeight()).isEqualTo(30);
        assertThat(config.referenceCount()).isEqualTo(1);
        assertThat(config.prompt()).isEqualTo("a fox");
    }
}
