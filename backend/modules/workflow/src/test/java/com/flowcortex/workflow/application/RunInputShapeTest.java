package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.FilmWorkflow;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunInputShapeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static MediaJobInput input(String key) {
        return new MediaJobInput(key, "media", "runs/r/inputs/" + key);
    }

    @Test
    void noBindingsIsNull() {
        assertThat(RunInputShape.storedInput(List.of())).isNull();
    }

    @Test
    void theOneMediaBindingIsAnObject() throws Exception {
        JsonNode json = MAPPER.readTree(RunInputShape.storedInput(List.of(input("media"))));

        assertThat(json.isObject()).isTrue();
        assertThat(json.get("key").asText()).isEqualTo("media");
        assertThat(json.get("objectKey").asText()).isEqualTo("runs/r/inputs/media");
    }

    @Test
    void imageBindingsAreAnArrayInPositionOrder() throws Exception {
        JsonNode json = MAPPER.readTree(RunInputShape.storedInput(List.of(input("image_1"), input("image_2"))));

        assertThat(json.isArray()).isTrue();
        assertThat(json).hasSize(2);
        assertThat(json.get(0).get("key").asText()).isEqualTo("image_1");
        assertThat(json.get(1).get("key").asText()).isEqualTo("image_2");
    }

    @Test
    void aPhotoSceneOfAComposedRunReadsOnlyItsOwnPhotoAsImage() throws Exception {
        String stored = RunInputShape.forStep(ComposedVideoWorkflow.ID, "{\"runInput\":\"image_2\"}", true,
                "upload", List.of(input("image_1"), input("image_2")));

        JsonNode json = MAPPER.readTree(stored);
        assertThat(json).hasSize(1);
        assertThat(json.get(0).get("key").asText()).isEqualTo("image");
        assertThat(json.get(0).get("objectKey").asText()).isEqualTo("runs/r/inputs/image_2");
    }

    @Test
    void aGeneratedSceneAndTheJoinOfAComposedRunReadNoUpload() {
        List<MediaJobInput> photos = List.of(input("image_1"), input("image_2"));
        for (String config : new String[] {"{\"motion\":\"zoom_in\",\"outputInputs\":[]}",
                "{\"aspectRatio\":\"9:16\"}", null}) {
            assertThat(RunInputShape.forStep(ComposedVideoWorkflow.ID, config, true, "upload", photos)).isNull();
        }
    }

    @Test
    void anyOtherRunKeepsTheUploadRuleWhateverItsConfigSays() {
        UUID other = UUID.randomUUID();
        List<MediaJobInput> photos = List.of(input("image_1"), input("image_2"));
        String config = "{\"runInput\":\"image_2\"}";

        assertThat(RunInputShape.forStep(other, config, true, "upload", photos)).isEqualTo("upload");
        assertThat(RunInputShape.forStep(other, config, false, "upload", photos)).isNull();
    }

    @Test
    void aFilmStepReadsSeveralNamedInputsInTheOrderItListsThem() throws Exception {
        String stored = RunInputShape.forStep(FilmWorkflow.ID,
                "{\"runInput\":[\"place\",{\"source\":\"voice_b\",\"as\":\"clip_1\"}]}", false, null,
                List.of(input("voice_b"), input("other"), input("place")));

        JsonNode json = MAPPER.readTree(stored);
        assertThat(json).hasSize(2);
        assertThat(json.get(0).get("key").asText()).isEqualTo("place");
        assertThat(json.get(1).get("key").asText()).isEqualTo("clip_1");
        assertThat(json.get(1).get("objectKey").asText()).isEqualTo("runs/r/inputs/voice_b");
    }

    @Test
    void aFilmStepThatNamesNoInputReadsNone() {
        assertThat(RunInputShape.forStep(FilmWorkflow.ID, "{}", true, "upload", List.of(input("a")))).isNull();
    }

    @Test
    void aSingleImageBindingIsAnArrayOfOne() throws Exception {
        JsonNode json = MAPPER.readTree(RunInputShape.storedInput(List.of(input("image_1"))));

        assertThat(json.isArray()).isTrue();
        assertThat(json).hasSize(1);
    }
}
