package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobInput;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StoredWithOutputsResolverTest {

    private static final UUID RUN_ID = UUID.fromString("00000000-0000-0000-0000-000000000123");
    private static final String STORED = """
            [{"key":"image_1","bucket":"uploads","objectKey":"owner/image-1"},
             {"key":"image_2","bucket":"uploads","objectKey":"owner/image-2"}]
            """;
    private static final String CONFIG = """
            {"profile":"vertical_ad_v1","outputInputs":[
              {"stepOrder":3,"outputName":"speech.wav","inputKey":"speech"}
            ]}
            """;
    private final StoredWithOutputsResolver resolver = new StoredWithOutputsResolver();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void appendsTheNamedOutputAfterStoredInputs() throws Exception {
        String speechKey = "runs/" + RUN_ID + "/steps/3/attempts/1/speech.wav";
        String resolved = resolver.resolve(STORED, CONFIG, Map.of(3, outputs("speech.wav", speechKey)), RUN_ID, 4);

        assertThat(json.readValue(resolved, new TypeReference<List<MediaJobInput>>() { }))
                .containsExactly(
                        new MediaJobInput("image_1", "uploads", "owner/image-1"),
                        new MediaJobInput("image_2", "uploads", "owner/image-2"),
                        new MediaJobInput("speech", "media", speechKey));
    }

    @Test
    void rejectsMissingDuplicateAndForeignOutputs() {
        assertThatThrownBy(() -> resolver.resolve(STORED, CONFIG, Map.of(), RUN_ID, 4))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("has no accepted outputs");

        String duplicates = "[" + output("speech.wav", validKey()) + "," + output("speech.wav", validKey()) + "]";
        assertThatThrownBy(() -> resolver.resolve(STORED, CONFIG, Map.of(3, duplicates), RUN_ID, 4))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("exactly one output");

        String foreignKey = "runs/" + UUID.randomUUID() + "/steps/3/speech.wav";
        assertThatThrownBy(() -> resolver.resolve(STORED, CONFIG,
                Map.of(3, outputs("speech.wav", foreignKey)), RUN_ID, 4))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("outside its run prefix");
    }

    @Test
    void rejectsAnInputKeyThatDuplicatesAStoredBinding() {
        String config = CONFIG.replace("\"speech\"", "\"image_1\"");

        assertThatThrownBy(() -> resolver.resolve(STORED, config, Map.of(3, outputs("speech.wav", validKey())),
                RUN_ID, 4))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("unique");
    }

    @Test
    void skipsAnOptionalMappingWhoseSourceStepLacksTheOutput() throws Exception {
        String config = """
                {"profile":"vertical_ad_v1","outputInputs":[
                  {"stepOrder":4,"outputName":"speech.wav","inputKey":"speech"},
                  {"stepOrder":4,"outputName":"words.json","inputKey":"speech_words","optional":true}
                ]}
                """;
        String speechKey = stepKey(4, "speech.wav");
        String olderWorker = "[" + output("speech.wav", speechKey) + ","
                + output("manifest.json", stepKey(4, "manifest.json")) + "]";

        String resolved = resolver.resolve(STORED, config, Map.of(4, olderWorker), RUN_ID, 7);

        assertThat(json.readValue(resolved, new TypeReference<List<MediaJobInput>>() { }))
                .extracting(MediaJobInput::key)
                .containsExactly("image_1", "image_2", "speech");

        String wordsKey = stepKey(4, "words.json");
        String currentWorker = "[" + output("speech.wav", speechKey) + "," + output("words.json", wordsKey) + "]";
        assertThat(json.readValue(resolver.resolve(STORED, config, Map.of(4, currentWorker), RUN_ID, 7),
                new TypeReference<List<MediaJobInput>>() { }))
                .contains(new MediaJobInput("speech_words", "media", wordsKey));
    }

    @Test
    void stillRejectsAMissingOutputThatIsNotOptional() {
        String config = """
                {"profile":"vertical_ad_v1","outputInputs":[
                  {"stepOrder":5,"outputName":"clip.mp4","inputKey":"generated_video_1"}
                ]}
                """;

        assertThatThrownBy(() -> resolver.resolve(STORED, config,
                Map.of(5, outputs("manifest.json", stepKey(5, "manifest.json"))), RUN_ID, 7))
                .isInstanceOfSatisfying(StepFailedException.class,
                        e -> assertThat(e.code()).isEqualTo("contract_violation"))
                .hasMessage("Step 5 must have exactly one output named clip.mp4");
    }

    @Test
    void optionalOnlyExcusesAMissingFileOfAStepThatProducedOutputs() {
        String typo = """
                {"outputInputs":[{"stepOrder":4,"outputName":"words.json","inputKey":"speech_words",
                  "optional":"true"}]}
                """;
        assertThatThrownBy(() -> resolver.resolve(STORED, typo,
                Map.of(4, outputs("words.json", stepKey(4, "words.json"))), RUN_ID, 7))
                .isInstanceOfSatisfying(StepFailedException.class,
                        e -> assertThat(e.code()).isEqualTo("contract_violation"))
                .hasMessage("outputInputs.optional must be a boolean");

        String optional = typo.replace("\"true\"", "true");
        String duplicates = "[" + output("words.json", stepKey(4, "words.json")) + ","
                + output("words.json", stepKey(4, "words.json")) + "]";
        assertThatThrownBy(() -> resolver.resolve(STORED, optional, Map.of(4, duplicates), RUN_ID, 7))
                .isInstanceOf(StepFailedException.class)
                .hasMessage("Step 4 must have exactly one output named words.json");
        assertThatThrownBy(() -> resolver.resolve(STORED, optional, Map.of(), RUN_ID, 7))
                .isInstanceOf(StepFailedException.class)
                .hasMessage("Step 4 has no accepted outputs");
    }

    private static String stepKey(int stepOrder, String name) {
        return "runs/" + RUN_ID + "/steps/" + stepOrder + "/attempts/1/" + name;
    }

    private static String outputs(String name, String key) {
        return "[" + output(name, key) + "]";
    }

    private static String output(String name, String key) {
        return "{\"name\":\"" + name + "\",\"bucket\":\"media\",\"objectKey\":\"" + key
                + "\",\"mime\":\"audio/wav\",\"bytes\":42}";
    }

    private static String validKey() {
        return "runs/" + RUN_ID + "/steps/3/attempts/1/speech.wav";
    }
}
