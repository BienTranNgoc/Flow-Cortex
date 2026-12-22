package com.flowcortex.workflow.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import com.flowcortex.workflow.application.StepTypesView;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The wire shape of one step-types entry: list item fields nest like object fields, and the pin says if it is required. */
class StepTypeResponseTest {

    private static final StepTypesView.Files NO_FILES = new StepTypesView.Files(null, null, false, false);

    private static StepTypeResponse of(String type, StepParamSchema schema, boolean pinRequired) {
        return of(type, schema, pinRequired, NO_FILES);
    }

    private static StepTypeResponse of(String type, StepParamSchema schema, boolean pinRequired,
            StepTypesView.Files files) {
        return StepTypeResponse.from(
                new StepTypesView.Entry(type, schema, List.of(), List.of(), null, pinRequired, files));
    }

    @Test
    void theFilesObjectPublishesSlotsOutputsAndTheSourceFlags() {
        StepTypesView.Files files = new StepTypesView.Files(
                List.of(new StepTypesView.FileSlot("clip", true, 2, 20, true, List.of("video"), false)),
                List.of(new StepTypesView.FileOutput("video.mp4", "video")), true, true);

        StepTypeResponse.StepFilesResponse published = of("concat_video", StepParamSchema.open(), false, files).files();

        assertThat(published.source()).isTrue();
        assertThat(published.remoteSourcesOnly()).isTrue();
        assertThat(published.inputs()).containsExactly(
                new StepTypeResponse.StepFileSlotResponse("clip", true, 2, 20, true, List.of("video"), false));
        assertThat(published.outputs())
                .containsExactly(new StepTypeResponse.StepFileOutputResponse("video.mp4", "video"));
    }

    @Test
    void anUndeclaredFilesListStaysNullAndADeclaredEmptyOneStaysEmpty() {
        StepTypeResponse.StepFilesResponse undeclared = of("llm.text", StepParamSchema.open(), false).files();
        StepTypeResponse.StepFilesResponse none = of("echo", StepParamSchema.open(), false,
                new StepTypesView.Files(List.of(), List.of(), false, false)).files();

        assertThat(undeclared.inputs()).isNull();
        assertThat(undeclared.outputs()).isNull();
        assertThat(none.inputs()).isEmpty();
        assertThat(none.outputs()).isEmpty();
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
