package com.flowcortex.llm.api.image;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks {@link ImageModelFacts} against {@code image-param-contracts.xood.json}, which is the six image
 * keys of Xood's {@code IMAGE_PARAM_CONTRACTS}, taken at commit 0498ca9aa with:
 * <pre>
 * git -C /home/bientran/Desktop/Xood/.gitnexus-ref/xood-backend show \
 *   0498ca9aa:src/providers/contracts/image-param-contracts.ts | node -e '
 *   const s = require("fs").readFileSync(0, "utf8");
 *   const NUM_1_TO_4 = [1, 2, 3, 4];
 *   const all = eval("(" + s.match(/export const IMAGE_PARAM_CONTRACTS[^=]*= (\{[\s\S]*?\n\});/)[1] + ")");
 *   const keys = ["nano-banana", "nano-banana-pro", "nano-banana-2", "nano-banana-2-lite", "imagen-4", "ideogram"];
 *   const out = {}; for (const k of keys) { out[k] = all[k]; }
 *   console.log(JSON.stringify(out, null, 2));' > image-param-contracts.xood.json
 * </pre>
 */
class ImageModelFactsTest {

    private static final Set<String> SIX_KEYS = Set.of("nano-banana", "nano-banana-pro", "nano-banana-2",
            "nano-banana-2-lite", "imagen-4", "ideogram");

    /** Models served by a provider we run, not part of Xood's contract fixture. */
    private static final Set<String> LOCAL_KEYS = Set.of("flux-schnell");

    private static JsonNode fixture() throws IOException {
        try (InputStream in = ImageModelFactsTest.class.getResourceAsStream("/image-param-contracts.xood.json")) {
            return JsonMapper.builder().build().readTree(in);
        }
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asString()));
        return values;
    }

    private static boolean present(JsonNode contract, String param) {
        return contract.has(param) && contract.get(param).get("present").asBoolean();
    }

    @Test
    void theFixtureCarriesExactlyTheSixKeysAndTheTableCoversThem() throws IOException {
        Set<String> fixtureKeys = new TreeSet<>();
        fixture().propertyNames().forEach(fixtureKeys::add);

        assertThat(fixtureKeys).isEqualTo(new TreeSet<>(SIX_KEYS));
        Set<String> xoodKeys = new TreeSet<>(ImageModelFacts.all().keySet());
        xoodKeys.removeAll(LOCAL_KEYS);
        assertThat(xoodKeys).isEqualTo(SIX_KEYS);
    }

    @Test
    void theSelfHostedFluxModelHasItsOwnLocalFactsOutsideTheXoodContract() {
        ImageModelFacts flux = ImageModelFacts.forModel("flux-schnell").orElseThrow();

        assertThat(ImageModelFacts.all()).containsEntry("flux-schnell", flux);
        assertThat(flux.modelKey()).isEqualTo("flux-schnell");
        assertThat(flux.aspectRatio().orElseThrow().values()).containsExactly("1:1", "16:9", "9:16", "4:3", "3:4");
        assertThat(flux.aspectRatio().orElseThrow().defaultValue()).contains("1:1");
        assertThat(flux.maxCount()).isEqualTo(4);
        assertThat(flux.defaultCount()).isEqualTo(1);
        assertThat(flux.seed()).isTrue();
        assertThat(flux.outputFormat()).isEmpty();
        assertThat(flux.style()).isEmpty();
        assertThat(flux.magicPrompt()).isEmpty();
        assertThat(flux.negativePrompt()).isFalse();
        assertThat(flux.imageWeight()).isFalse();
        assertThat(flux.maxReferenceImages()).isZero();
    }

    @Test
    void aReferenceImageOnTheFluxModelIsRefused() {
        ImageModelFacts flux = ImageModelFacts.forModel("flux-schnell").orElseThrow();
        ImageRequest request = new ImageRequest("a red cup", null, null, null,
                List.of(new ImageRequest.ReferenceImage(new byte[] {1}, "image/png")), null, null, null, null, null);

        assertThat(ImageRequestCheck.check(flux, request)).contains("referenceImages");
    }

    @Test
    void theThreeIdeogramTiersTakeTheIdeogramContractFacts() {
        ImageModelFacts contract = ImageModelFacts.all().get("ideogram");

        for (String tier : List.of("ideogram-v3-turbo", "ideogram-v3-default", "ideogram-v3-quality")) {
            assertThat(ImageModelFacts.forModel(tier)).as(tier).contains(contract);
        }
    }

    @Test
    void theBareIdeogramContractKeyIsNotAModelKey() {
        assertThat(ImageModelFacts.forModel("ideogram")).isEmpty();
    }

    @Test
    void everyOtherContractKeyResolvesToItself() {
        for (String key : SIX_KEYS) {
            if (!key.equals("ideogram")) {
                assertThat(ImageModelFacts.forModel(key)).as(key).contains(ImageModelFacts.all().get(key));
            }
        }
    }

    @Test
    void anUnknownKeyHasNoFacts() {
        assertThat(ImageModelFacts.forModel("flux2-klein")).isEmpty();
        assertThat(ImageModelFacts.forModel(null)).isEmpty();
    }

    @Test
    void everyValueOfEveryKeyEqualsTheXoodFixture() throws IOException {
        JsonNode fixture = fixture();
        for (String key : SIX_KEYS) {
            JsonNode contract = fixture.get(key);
            ImageModelFacts facts = ImageModelFacts.all().get(key);

            assertThat(facts.modelKey()).as(key).isEqualTo(key);
            assertChoice(key + ".aspectRatio", contract, "aspectRatio", facts.aspectRatio());
            assertChoice(key + ".outputFormat", contract, "outputFormat", facts.outputFormat());
            assertChoice(key + ".style", contract, "style", facts.style());
            assertChoice(key + ".magicPrompt", contract, "magicPrompt", facts.magicPrompt());
            assertThat(facts.seed()).as(key + ".seed").isEqualTo(present(contract, "seed"));
            assertThat(facts.negativePrompt()).as(key + ".negativePrompt")
                    .isEqualTo(present(contract, "negativePrompt"));
            assertThat(facts.imageWeight()).as(key + ".imageWeight").isEqualTo(present(contract, "imageWeight"));
            assertCount(key, contract, facts);
            JsonNode references = contract.get("referenceImages");
            assertThat(facts.maxReferenceImages()).as(key + ".referenceImages")
                    .isEqualTo(references.get("present").asBoolean() ? references.get("maxItems").asInt() : 0);
        }
    }

    private static void assertChoice(String label, JsonNode contract, String param,
                                     Optional<ImageModelFacts.Choice> actual) {
        if (!present(contract, param)) {
            assertThat(actual).as(label).isEmpty();
            return;
        }
        JsonNode spec = contract.get(param);
        assertThat(actual).as(label).isPresent();
        assertThat(actual.get().values()).as(label + ".values").isEqualTo(strings(spec.get("values")));
        assertThat(actual.get().defaultValue()).as(label + ".default")
                .isEqualTo(Optional.ofNullable(spec.get("default")).map(JsonNode::asString));
    }

    private static void assertCount(String key, JsonNode contract, ImageModelFacts facts) {
        JsonNode spec = contract.get("numImages");
        if (!spec.get("present").asBoolean()) {
            assertThat(facts.maxCount()).as(key + ".numImages").isZero();
            assertThat(facts.defaultCount()).as(key + ".numImages default").isZero();
            return;
        }
        List<String> expected = strings(spec.get("values"));
        List<String> actual = new ArrayList<>();
        for (int count = 1; count <= facts.maxCount(); count++) {
            actual.add(String.valueOf(count));
        }
        assertThat(actual).as(key + ".numImages values").isEqualTo(expected);
        assertThat(facts.defaultCount()).as(key + ".numImages default").isEqualTo(spec.get("default").asInt());
    }

    @Test
    void aSingleImageModelHasNoCountAndAMultiImageModelCapsAtFour() {
        Map<String, ImageModelFacts> all = ImageModelFacts.all();

        assertThat(all.get("nano-banana-pro").maxCount()).isZero();
        assertThat(all.get("nano-banana-2").maxCount()).isZero();
        assertThat(all.get("nano-banana-2-lite").maxCount()).isZero();
        assertThat(all.get("nano-banana").maxCount()).isEqualTo(4);
        assertThat(all.get("imagen-4").maxCount()).isEqualTo(4);
        assertThat(all.get("ideogram").maxCount()).isEqualTo(4);
    }

    @Test
    void theModelKeysAreTheNineRunnableKeysAndEveryOneHasFacts() {
        assertThat(ImageModelFacts.modelKeys()).containsExactly("flux-schnell", "ideogram-v3-default",
                "ideogram-v3-quality", "ideogram-v3-turbo", "imagen-4", "nano-banana", "nano-banana-2", "nano-banana-2-lite",
                "nano-banana-pro");
        ImageModelFacts.modelKeys().forEach(key -> assertThat(ImageModelFacts.forModel(key)).as(key).isPresent());
    }
}
