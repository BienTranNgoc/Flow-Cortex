package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.NewWorkflowStep;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KnownStepTypesTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private List<String> violationsOf(NewWorkflowStep... steps) {
        return violationsOf(Set.of(), steps);
    }

    private List<String> violationsOf(Set<String> outputInputTypes, NewWorkflowStep... steps) {
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations = validator.validate(
                new KnownStepTypes.Definition(List.of(steps), Set.of("echo", "reader"), Set.of(), Set.of(), Set.of(),
                        Set.of(), Map.of(), outputInputTypes, Map.of()));
        return violations.stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted()
                .toList();
    }

    private static NewWorkflowStep review(String config) {
        return new NewWorkflowStep("review", "qa.review", null, config);
    }

    @Test
    void qaReviewWithoutConfigOrWithInstructionIsValid() {
        assertThat(violationsOf(review(null))).isEmpty();
        assertThat(violationsOf(review("{}"))).isEmpty();
        assertThat(violationsOf(review("{\"instruction\":\"Ask about tone and audience\"}"))).isEmpty();
        assertThat(violationsOf(review("{\"instruction\":\"" + "a".repeat(2000) + "\"}"))).isEmpty();
    }

    @Test
    void qaReviewWithAnotherKeyIsRefusedAtStepsConfig() {
        assertThat(violationsOf(new NewWorkflowStep("first", "echo", null), review("{\"model\":\"x\"}")))
                .containsExactly("steps[1].config qa.review config takes only an instruction; found 'model'");
        assertThat(violationsOf(review("{\"instruction\":7}")))
                .containsExactly("steps[0].config qa.review instruction must be text");
    }

    @Test
    void instructionOver2000IsRefused() {
        assertThat(violationsOf(review("{\"instruction\":\"" + "a".repeat(2001) + "\"}")))
                .containsExactly("steps[0].config qa.review instruction is over 2000 characters");
    }

    @Test
    void qaReviewWithOutputInputsIsRefused() {
        String config = "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"a.wav\",\"inputKey\":\"a\"}]}";

        assertThat(violationsOf(new NewWorkflowStep("first", "echo", null), review(config)))
                .containsExactly("steps[1].config only a remote step reads outputInputs; 'qa.review' runs inline");
    }

    @Test
    void anInlineTypeThatReadsOutputInputsAcceptsTheDeclarationWhileOtherInlineTypesStillRefuseIt() {
        String config = "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"a.png\",\"inputKey\":\"a\"}]}";
        NewWorkflowStep first = new NewWorkflowStep("first", "echo", null);

        assertThat(violationsOf(Set.of("reader"), first, new NewWorkflowStep("read", "reader", null, config)))
                .isEmpty();
        assertThat(violationsOf(Set.of(), first, new NewWorkflowStep("read", "reader", null, config)))
                .containsExactly("steps[1].config only a remote step reads outputInputs; 'reader' runs inline");
        assertThat(violationsOf(Set.of("reader"), first, new NewWorkflowStep("again", "echo", null, config)))
                .containsExactly("steps[1].config only a remote step reads outputInputs; 'echo' runs inline");
    }

    @Test
    void anInlineTypeThatReadsOutputInputsStillHasItsDeclarationChecked() {
        String config = "{\"outputInputs\":[{\"stepOrder\":2,\"outputName\":\"a.png\",\"inputKey\":\"a\"}]}";

        assertThat(violationsOf(Set.of("reader"), new NewWorkflowStep("first", "echo", null),
                new NewWorkflowStep("read", "reader", null, config))).isNotEmpty();
    }

    @Test
    void qaReviewWithAConfigThatIsNotAJsonObjectIsRefused() {
        assertThat(violationsOf(review("[1]"))).containsExactly("steps[0].config config is not a JSON object");
        assertThat(violationsOf(review("{not json"))).containsExactly("steps[0].config config is not JSON");
    }

    private static final String FILE_REFUSAL =
            "'flip' needs a file from an earlier step, so it must read it through outputInputs";
    private static final String VIDEO_FROM_STEP_1 =
            "{\"outputInputs\":[{\"stepOrder\":1,\"outputName\":\"video\",\"inputKey\":\"video\"}]}";

    /** The registry's view of a workflow that mixes the run-upload types, an ingest, a link and a video operation. */
    private List<String> mediaViolationsOf(NewWorkflowStep... steps) {
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations = validator.validate(
                new KnownStepTypes.Definition(List.of(steps),
                        Set.of("echo", "probe", "extract_audio", "fetch_video", "ingest_video", "flip"),
                        Set.of("probe", "extract_audio", "flip"),
                        Set.of("probe", "extract_audio", "fetch_video", "flip"),
                        Set.of("ingest_video"), Set.of(),
                        Map.of("fetch_video", Set.of("audio", "video"), "flip", Set.of("flip.mp4")), Set.of(),
                        Map.of()));
        return violations.stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted()
                .toList();
    }

    private List<String> violationsWithSwitchedOff(Map<String, String> switchedOff, NewWorkflowStep... steps) {
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations = validator.validate(
                new KnownStepTypes.Definition(List.of(steps), Set.of("echo", "fail", "iterate"), Set.of(), Set.of(),
                        Set.of(), Set.of("echo", "fail"), Map.of(), Set.of(), switchedOff));
        return violations.stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted()
                .toList();
    }

    private static NewWorkflowStep step(String type, String config) {
        return new NewWorkflowStep(type, type, null, config);
    }

    @Test
    void aVideoOperationAsTheFirstStepIsRefused() {
        assertThat(mediaViolationsOf(step("flip", null))).containsExactly("steps[0].type " + FILE_REFUSAL);
    }

    @Test
    void aVideoOperationAfterAProbeWithNoOutputInputsIsRefused() {
        assertThat(mediaViolationsOf(step("probe", null), step("flip", null)))
                .containsExactly("steps[1].type " + FILE_REFUSAL);
    }

    @Test
    void aVideoOperationAfterAnIngestStepWithNoOutputInputsKeepsTheIngestSentence() {
        assertThat(mediaViolationsOf(step("ingest_video", null), step("flip", null)))
                .containsExactly("steps[1].type 'flip' follows an ingest step, so it must read the file through outputInputs");
    }

    @Test
    void aVideoOperationReadingALinkStepThroughOutputInputsIsSaved() {
        assertThat(mediaViolationsOf(step("fetch_video", "{\"url\":\"https://example.com/v\"}"),
                step("flip", VIDEO_FROM_STEP_1))).isEmpty();
    }

    @Test
    void aVideoOperationReadingATextStepIsRefused() {
        assertThat(mediaViolationsOf(step("echo", null), step("flip", VIDEO_FROM_STEP_1)))
                .containsExactly("steps[1].type " + FILE_REFUSAL);
    }

    @Test
    void aProbeAfterExtractAudioStillReadsTheRunUpload() {
        assertThat(mediaViolationsOf(step("extract_audio", null), step("probe", null))).isEmpty();
        assertThat(mediaViolationsOf(step("probe", null))).isEmpty();
    }

    @Test
    void aStepOfASwitchedOffTypeIsRefusedAtStepsTypeWithTheGivenText() {
        assertThat(violationsWithSwitchedOff(Map.of("fail", "fail is off"),
                new NewWorkflowStep("a", "echo", null), new NewWorkflowStep("b", "fail", null)))
                .containsExactly("steps[1].type fail is off");
    }

    @Test
    void anIterateStepWhoseChildTypeIsSwitchedOffIsRefusedAtThatStep() {
        NewWorkflowStep iterate = new NewWorkflowStep("each", "iterate", null,
                "{\"child\":{\"type\":\"fail\"},\"maxItems\":3}");

        assertThat(violationsWithSwitchedOff(Map.of("fail", "fail is off"), new NewWorkflowStep("a", "echo", null),
                iterate)).containsExactly("steps[1].type fail is off");
    }

    @Test
    void anEmptySwitchedOffMapAcceptsTheSameList() {
        NewWorkflowStep iterate = new NewWorkflowStep("each", "iterate", null,
                "{\"child\":{\"type\":\"fail\"},\"maxItems\":3}");

        assertThat(violationsWithSwitchedOff(Map.of(), new NewWorkflowStep("a", "echo", null),
                new NewWorkflowStep("b", "fail", null), iterate)).isEmpty();
    }

    @Test
    void aTextHoldingBracesAndDollarComesOutVerbatim() {
        String text = "off {type} ${user.name} {0} \\ $";

        assertThat(violationsWithSwitchedOff(Map.of("echo", text), new NewWorkflowStep("a", "echo", null)))
                .containsExactly("steps[0].type " + text);
    }
}
