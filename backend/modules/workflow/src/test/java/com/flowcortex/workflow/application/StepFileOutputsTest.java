package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.NewWorkflowStep;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** {@link StepFileOutputs} against {@code contracts/step-file-outputs.json}, which the worker tests also read. */
class StepFileOutputsTest {

    @Test
    void declarationsEqualTheContract() throws IOException {
        String dir = Objects.requireNonNull(System.getProperty("flowcortex.contracts.dir"),
                "system property flowcortex.contracts.dir is not set (see modules/workflow/build.gradle.kts)");
        JsonNode types = new ObjectMapper().readTree(Files.readString(Path.of(dir, "step-file-outputs.json")))
                .get("types");
        Map<String, Set<String>> contract = new TreeMap<>();
        types.fields().forEachRemaining(entry -> {
            Set<String> names = new TreeSet<>();
            entry.getValue().forEach(name -> names.add(name.asText()));
            contract.put(entry.getKey(), names);
        });

        Set<String> allTypes = new TreeSet<>(contract.keySet());
        allTypes.addAll(StepFileOutputs.all().keySet());
        for (String type : allTypes) {
            assertThat(StepFileOutputs.all().get(type))
                    .as("declared files of '%s' in StepFileOutputs vs contracts/step-file-outputs.json", type)
                    .isEqualTo(contract.get(type));
        }
    }

    private static List<String> violationsOfChain(String captionConfig) {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("link", "fetch_video", null, "{\"url\":\"https://example.com/v\"}"),
                new NewWorkflowStep("flip", "flip", null,
                        "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"video\"}]}"),
                new NewWorkflowStep("captions", "caption_burn", null, captionConfig));
        return validator.validate(new KnownStepTypes.Definition(steps,
                        Set.of("fetch_video", "flip", "caption_burn"), Set.of("flip", "caption_burn"),
                        Set.of("fetch_video", "flip", "caption_burn"), Set.of(), Set.of(), StepFileOutputs.all(),
                        Set.of(), Map.of()))
                .stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .toList();
    }

    @Test
    void aFlipFeedingCaptionBurnSavesWhenItNamesTheFileFlipRecords() {
        assertThat(violationsOfChain(
                "{\"words\":[{\"start\":0,\"end\":1,\"word\":\"a\"}],"
                + "\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"flip.mp4\",\"inputKey\":\"video\"}]}"))
                .isEmpty();
    }

    @Test
    void aFlipFeedingCaptionBurnIsRefusedWhenItNamesAFileFlipDoesNotRecord() {
        assertThat(violationsOfChain(
                "{\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"output.mp4\",\"inputKey\":\"video\"}]}"))
                .containsExactly("steps[2].config outputInputs reads 'output.mp4' from step 2, which records only: flip.mp4");
    }

    @Test
    void alignAudioDeclaresItsTwoFiles() {
        assertThat(StepFileOutputs.declared("align_audio"))
                .contains(Set.of("aligned-speech.wav", "alignment-manifest.json"));
    }

    @Test
    void imageGenDeclaresTwelveNamesAndNothingPastTheFourthImage() {
        Set<String> names = StepFileOutputs.declared("image.gen").orElseThrow();
        assertThat(names).hasSize(12).contains("image-1.png", "image-1.jpg", "image-4.webp")
                .doesNotContain("image-5.png", "image-0.png");
    }

    @Test
    void translateDeclaresNoFiles() {
        assertThat(StepFileOutputs.declared("translate")).contains(Set.of());
    }

    @Test
    void bothHumanStepsDeclareNoFiles() {
        for (String type : HumanSteps.TYPES) {
            assertThat(StepFileOutputs.declared(type)).as(type).contains(Set.of());
        }
    }

    @Test
    void anIterateStepIsUndeclaredBecauseItsFilesAreNamedByItsChildType() {
        assertThat(StepFileOutputs.declared(IterateStepConfig.TYPE)).isEqualTo(Optional.empty());
    }

    @Test
    void anUnlistedTypeIsUndeclared() {
        assertThat(StepFileOutputs.declared("something.new")).isEqualTo(Optional.empty());
    }

    @Test
    void ingestAndAudioStepsDeclareTheirFiles() {
        assertThat(StepFileOutputs.declared("ingest_video")).contains(Set.of("video"));
        assertThat(StepFileOutputs.declared("ingest_image")).contains(Set.of("image"));
        assertThat(StepFileOutputs.declared("separate_audio")).contains(Set.of("vocals.m4a", "no_vocals.m4a"));
        assertThat(StepFileOutputs.declared("compose_dub")).contains(Set.of("video.mp4"));
        assertThat(StepFileOutputs.declared("transcribe")).contains(Set.of());
        assertThat(StepFileOutputs.declared("compose_sales_dub")).contains(Set.of("dubbed.mp4"));
    }

    @Test
    void theKindFollowsTheExtensionOrTheBareName() {
        assertThat(StepFileOutputs.kindOf("video.mp4")).isEqualTo("video");
        assertThat(StepFileOutputs.kindOf("video")).isEqualTo("video");
        assertThat(StepFileOutputs.kindOf("vocals.m4a")).isEqualTo("audio");
        assertThat(StepFileOutputs.kindOf("speech.wav")).isEqualTo("audio");
        assertThat(StepFileOutputs.kindOf("audio")).isEqualTo("audio");
        assertThat(StepFileOutputs.kindOf("sheet.jpg")).isEqualTo("image");
        assertThat(StepFileOutputs.kindOf("image-2.webp")).isEqualTo("image");
        assertThat(StepFileOutputs.kindOf("clean.png")).isEqualTo("image");
        assertThat(StepFileOutputs.kindOf("image")).isEqualTo("image");
        assertThat(StepFileOutputs.kindOf("manifest.json")).isEqualTo("json");
        assertThatThrownBy(() -> StepFileOutputs.kindOf("notes.txt")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("notes.txt");
    }

    @Test
    void everyDeclaredNameHasOneKindAndOutputsListThemByName() {
        for (Map.Entry<String, Set<String>> declared : StepFileOutputs.all().entrySet()) {
            List<StepTypesView.FileOutput> outputs = StepFileOutputs.outputs(declared.getKey()).orElseThrow();
            assertThat(outputs).as(declared.getKey()).extracting(StepTypesView.FileOutput::name)
                    .containsExactlyElementsOf(declared.getValue());
            assertThat(outputs).as(declared.getKey())
                    .allSatisfy(output -> assertThat(output.kind()).isEqualTo(StepFileOutputs.kindOf(output.name())));
        }
        assertThat(StepFileOutputs.outputs("llm.text")).isEmpty();
        assertThat(StepFileOutputs.outputs("echo")).contains(List.of());
    }

    private static List<String> violationsOfIngestChain(String firstType, String flipConfig) {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        List<NewWorkflowStep> steps = List.of(
                new NewWorkflowStep("source", firstType, null, null),
                new NewWorkflowStep("flip", "flip", null, flipConfig));
        return validator.validate(new KnownStepTypes.Definition(steps,
                        Set.of(firstType, "flip"), Set.of("flip"), Set.of("flip"), Set.of(firstType), Set.of(),
                        StepFileOutputs.all(), Set.of(), Map.of()))
                .stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .toList();
    }

    @Test
    void aFlipReadingTheVideoOfAnIngestVideoStepSaves() {
        assertThat(violationsOfIngestChain("ingest_video",
                "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"video\"}]}"))
                .isEmpty();
    }

    @Test
    void aFlipReadingAnotherNameFromAnIngestVideoStepIsRefusedWithTheRecordedFile() {
        assertThat(violationsOfIngestChain("ingest_video",
                "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"clip.mp4\",\"inputKey\":\"video\"}]}"))
                .containsExactly("steps[1].config outputInputs reads 'clip.mp4' from step 1, which records only: video");
    }
}
