package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class BatchFormRowsTest {

    private static final List<InputField> FIELDS = List.of(
            new InputField("topic", "Chủ đề", null, InputField.LONG_TEXT, true, null, null, null, null, null),
            new InputField("count", "Count", null, InputField.NUMBER, false, "3", null, null, null, null));

    @Test
    void aHeaderNamesFieldsByKeyOrNameAndAnEmptyCellIsLeftOut() {
        assertThat(BatchFormRows.of(FIELDS, List.of("\uFEFFchủ đề,count", "\"Tea, \"\"green\"\"\",5", "Coffee,")))
                .containsExactly("{\"topic\":\"Tea, \\\"green\\\"\",\"count\":\"5\"}", "{\"topic\":\"Coffee\"}");
        assertThat(BatchFormRows.of(FIELDS, List.of("count;topic", "2;a,b")))
                .containsExactly("{\"count\":\"2\",\"topic\":\"a,b\"}");
    }

    @Test
    void aRowMayBeAJsonObject() {
        assertThat(BatchFormRows.of(FIELDS, List.of("{\"topic\":\"Tea\",\"count\":5}")))
                .containsExactly("{\"topic\":\"Tea\",\"count\":5}");
    }

    @Test
    void everyRefusedAnswerIsNamedByRowAndField() {
        assertThatThrownBy(() -> BatchFormRows.of(FIELDS, List.of("topic,count,size", "a,1", ",x", "b,1,9", "c,1,,7")))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getErrors()).containsOnlyKeys("rows[1].values.topic",
                                "rows[1].values.count", "rows[2].values.size", "rows[3]"));
    }

    @Test
    void aHeaderAloneAndPlainRowsAreRefusedAndTheErrorsAreBounded() {
        assertThatThrownBy(() -> BatchFormRows.of(FIELDS, List.of("topic")))
                .isInstanceOf(UnprocessableEntityException.class);
        assertThatThrownBy(() -> BatchFormRows.of(FIELDS, Collections.nCopies(400, "just text")))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getErrors()).hasSizeLessThanOrEqualTo(BatchFormRows.MAX_ERRORS));
    }
}
