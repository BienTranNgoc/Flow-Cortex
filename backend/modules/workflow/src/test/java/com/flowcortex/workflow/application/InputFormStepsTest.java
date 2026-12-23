package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class InputFormStepsTest {

    private static final Predicate<String> TAKES_UPLOAD = type -> type.equals("probe") || type.equals("ingest_image");
    private static final InputField TOPIC = field("topic", InputField.SHORT_TEXT, true);

    private static InputField field(String key, String type, boolean required) {
        return new InputField(key, key, null, type, required, null, null, null, null, null);
    }

    private static StepDef step(int order, String type, String inputRef) {
        return new StepDef(order, null, type, null, inputRef);
    }

    private static Map<Integer, String> codes(List<InputField> fields, StepDef... steps) {
        return InputFormSteps.faults(fields, List.of(steps), TAKES_UPLOAD).entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().code()));
    }

    @Test
    void aStepMayReadATextFieldOnlyIfTheFormHasIt() {
        assertThat(codes(List.of(TOPIC), step(1, "echo", "{input:topic}"), step(2, "echo", "{step:1}"))).isEmpty();
        assertThat(codes(List.of(TOPIC), step(1, "echo", null), step(2, "echo", "{input:gone}")))
                .isEqualTo(Map.of(2, "workflow.reference.unknownField"));
        assertThat(codes(List.of(), step(1, "echo", "{input:topic}")))
                .isEqualTo(Map.of(1, "workflow.reference.unknownField"));
    }

    @Test
    void aFormAsksForAFileExactlyWhenTheFirstStepTakesOne() {
        InputField photo = field("photo", InputField.FILE, true);
        InputField second = field("second", InputField.FILE, false);

        assertThat(codes(List.of(photo), step(1, "probe", null))).isEmpty();
        assertThat(codes(List.of(photo, second), step(1, "ingest_image", null))).isEmpty();
        assertThat(codes(List.of(photo), step(1, "echo", null)))
                .isEqualTo(Map.of(1, "workflow.form.fileNotTaken"));
        assertThat(codes(List.of(TOPIC, second), step(1, "probe", null)))
                .isEqualTo(Map.of(1, "workflow.form.fileNeeded"));
        assertThat(codes(List.of(photo, second), step(1, "probe", null)))
                .isEqualTo(Map.of(1, "workflow.form.oneFileOnly"));
    }

    @Test
    void aWorkflowWithoutAFormOrReferencesHasNoFaultWhateverItsFirstStepTakes() {
        assertThat(codes(List.of(), step(1, "probe", null), step(2, "echo", "{step:1.title}"))).isEmpty();
    }

    @Test
    void theCheckNamesTheStepUnderTheIncompleteCode() {
        assertThatThrownBy(() -> InputFormSteps.check(List.of(), List.of(step(1, "echo", "{input:topic}")),
                TAKES_UPLOAD)).isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo(WorkflowReadinessGuard.CODE);
                    assertThat(refused.getErrors()).containsOnlyKeys("step1");
                });
    }
}
