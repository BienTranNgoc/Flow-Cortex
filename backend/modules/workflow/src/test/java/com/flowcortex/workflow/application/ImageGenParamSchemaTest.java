package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.ParamField.Kind;
import com.flowcortex.workflow.api.StepParamSchema;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The {@code image.gen} schema agrees with {@link ImageGenConfig}, the rule that judges the same configs. */
class ImageGenParamSchemaTest {

    private static final StepParamSchema SCHEMA = StepParamSchemas.schemaOf("image.gen");
    private static final String REFERENCE = "\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"image\","
            + "\"inputKey\":\"ref\"}]";

    private static ParamField field(String key) {
        return SCHEMA.fields().stream().filter(f -> f.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError("image.gen declares no '" + key + "'"));
    }

    private static String schemaFault(String config) {
        return StepConfigRules.schemaFault("image.gen", config, StepParamSchemas::schemaOf);
    }

    @Test
    void theSchemaIsClosedListsEveryKeyButTheModelAndNeverTheTier() {
        assertThat(SCHEMA.declared()).isTrue();
        assertThat(SCHEMA.closed()).isTrue();
        assertThat(SCHEMA.fields()).extracting(ParamField::key).containsExactly("prompt", "numImages", "aspectRatio",
                "outputFormat", "seed", "style", "magicPrompt", "negativePrompt", "imageWeight", "outputInputs");
        assertThat(SCHEMA.fields()).allMatch(f -> !f.required());
    }

    @Test
    void boundsAreOnlyTheOnesEveryModelRefusesOutsideOf() {
        assertThat(field("prompt").maxLength()).isEqualTo(8000);
        assertThat(field("negativePrompt").maxLength()).isEqualTo(2000);
        assertThat(field("seed").min()).isEqualByComparingTo("0");
        assertThat(field("seed").max()).isEqualByComparingTo("2147483647");
        assertThat(field("imageWeight").min()).isEqualByComparingTo("1");
        assertThat(field("imageWeight").max()).isEqualByComparingTo("100");
        assertThat(field("numImages").kind()).isEqualTo(Kind.INTEGER);
        assertThat(field("numImages").min()).isEqualByComparingTo("1");
        for (String key : List.of("aspectRatio", "outputFormat", "style", "magicPrompt")) {
            assertThat(field(key).kind()).as(key).isEqualTo(Kind.TEXT);
            assertThat(field(key).choices()).as(key).isNull();
        }
    }

    @Test
    void theReaderRefusalsAtSaveTimeStayWithTheRuleAndTheSchemaAddsThePath() {
        assertThat(schemaFault("{\"model\":\"nano-banana\",\"numVariants\":2}")).isEqualTo("numVariants: UNKNOWN_KEY");
        assertThat(schemaFault("{\"model\":\"nano-banana\",\"seed\":-1}")).isEqualTo("seed: OUT_OF_RANGE (0..2147483647)");
        assertThat(schemaFault("{\"model\":\"nano-banana\",\"imageWeight\":101," + REFERENCE + "}"))
                .isEqualTo("imageWeight: OUT_OF_RANGE (1..100)");
        assertThat(schemaFault("{\"model\":\"nano-banana\",\"outputInputs\":[{\"stepOrder\":1,"
                + "\"outputName\":\"image\"}]}")).isEqualTo("outputInputs[0].inputKey: REQUIRED");
    }

    @Test
    void everyConfigTheRuleAcceptsPassesTheSchema() {
        List<String> configs = new ArrayList<>();
        for (String model : ImageModelFacts.modelKeys()) {
            configs.add("{\"model\":\"" + model + "\"}");
            configs.add("{\"model\":\"" + model + "\",\"prompt\":\"a cat\",\"negativePrompt\":\"blur\"}");
            configs.add("{\"model\":\"" + model + "\",\"seed\":0}");
            configs.add("{\"model\":\"" + model + "\",\"seed\":2147483647,\"numImages\":1}");
            configs.add("{\"model\":\"" + model + "\"," + REFERENCE + "}");
            configs.add("{\"model\":\"" + model + "\",\"imageWeight\":100," + REFERENCE + "}");
        }

        int accepted = 0;
        for (String config : configs) {
            if (ImageGenConfig.fault(config) == null) {
                accepted++;
                assertThat(schemaFault(config)).as("schema on %s", config).isNull();
            }
        }
        assertThat(accepted).as("configs the rule accepts").isGreaterThanOrEqualTo(ImageModelFacts.modelKeys().size() * 2);
    }
}
