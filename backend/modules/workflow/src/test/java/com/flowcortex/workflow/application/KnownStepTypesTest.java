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
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations = validator.validate(
                new KnownStepTypes.Definition(List.of(steps), Set.of("echo"), Set.of(), Set.of(), Set.of(), Set.of(),
                        Map.of(), Map.of()));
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
    void qaReviewWithAConfigThatIsNotAJsonObjectIsRefused() {
        assertThat(violationsOf(review("[1]"))).containsExactly("steps[0].config config is not a JSON object");
        assertThat(violationsOf(review("{not json"))).containsExactly("steps[0].config config is not JSON");
    }

    private List<String> violationsWithSwitchedOff(Map<String, String> switchedOff, NewWorkflowStep... steps) {
        Set<ConstraintViolation<KnownStepTypes.Definition>> violations = validator.validate(
                new KnownStepTypes.Definition(List.of(steps), Set.of("echo", "fail", "iterate"), Set.of(), Set.of(),
                        Set.of(), Set.of("echo", "fail"), Map.of(), switchedOff));
        return violations.stream()
                .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                .sorted()
                .toList();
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
