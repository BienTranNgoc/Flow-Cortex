package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import com.flowcortex.workflow.application.StepTypesView;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The wire shape of one step-types entry: list item fields nest like object fields, and the pin says if it is required. */
class StepTypeResponseTest {

    private static StepTypeResponse of(String type, StepParamSchema schema, boolean pinRequired) {
        return StepTypeResponse.from(new StepTypesView.Entry(type, schema, List.of(), List.of(), null, pinRequired));
    }

    @Test
    void aListFieldWithItemFieldsPublishesThemNestedAsFields() {
        StepParamSchema schema = StepParamSchema.open(ParamField.list("outputInputs", false,
                ParamField.integer("stepOrder").asRequired().atLeast(1), ParamField.text("inputKey").asRequired()));

        StepTypeResponse.ParamFieldResponse list = of("flip", schema, false).schema().fields().getFirst();

        assertThat(list.kind()).isEqualTo("list");
        assertThat(list.fields()).extracting(StepTypeResponse.ParamFieldResponse::key)
                .containsExactly("stepOrder", "inputKey");
        assertThat(list.fields().getFirst().kind()).isEqualTo("integer");
        assertThat(list.fields().getFirst().required()).isTrue();
        assertThat(list.fields().getFirst().min()).isEqualByComparingTo("1");
    }

    @Test
    void aListFieldWithoutItemFieldsPublishesNoFields() {
        StepParamSchema schema = StepParamSchema.open(ParamField.list("tags", false));

        assertThat(of("x", schema, false).schema().fields().getFirst().fields()).isEmpty();
    }

    @Test
    void thePinCarriesWhetherAModelMustBeChosen() {
        assertThat(of("image.gen", StepParamSchema.open(), true).pin().required()).isTrue();
        assertThat(of("llm.text", StepParamSchema.open(), false).pin().required()).isFalse();
    }
}
