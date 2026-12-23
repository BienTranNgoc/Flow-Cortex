package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.InputField;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class InputFormTest {

    private static InputField text(String key, String label) {
        return new InputField(key, label, null, InputField.SHORT_TEXT, false, null, null, null, null, null);
    }

    @Test
    void aFormIsReadBackAsItWasStoredAndNoFieldsMeansNoForm() {
        List<InputField> fields = List.of(
                new InputField("size", "Size", "In cm", InputField.NUMBER, true, "2", null, new BigDecimal("0.5"),
                        BigDecimal.TEN, null),
                new InputField("colour", "Colour", null, InputField.CHOICE, false, "red", null, null, null,
                        List.of("red", "blue")));

        assertThat(InputForm.read(InputForm.write(fields))).isEqualTo(fields);
        assertThat(InputForm.write(List.of())).isNull();
        assertThat(InputForm.read((String) null)).isEmpty();
    }

    @Test
    void normalizingTrimsAndDropsTheLimitsAnotherTypeUses() {
        InputField field = InputForm.normalized(List.of(new InputField(" a ", " A ", " ", InputField.LINK, false, "",
                5, BigDecimal.ONE, BigDecimal.TEN, List.of("x")))).getFirst();

        assertThat(field).isEqualTo(new InputField("a", "A", null, InputField.LINK, false, null, null, null, null,
                List.of()));
    }

    @Test
    void eachFaultyFieldIsNamedAtItsPath() {
        List<InputField> fields = List.of(text("Bad key", "A"), text("a", null), text("a", "Twice"),
                new InputField("b", "B", null, "colour", false, null, null, null, null, null),
                new InputField("c", "C", null, InputField.CHOICE, false, null, null, null, null, List.of("x", "x")),
                new InputField("d", "D", null, InputField.NUMBER, false, null, null, BigDecimal.TEN, BigDecimal.ONE,
                        null),
                new InputField("e", "E", null, InputField.DATE, false, "soon", null, null, null, null),
                new InputField("f", "F", null, InputField.FILE, false, "x", null, null, null, null),
                new InputField("g", "G", null, InputField.SHORT_TEXT, false, null, 256, null, null, null));

        assertThat(InputForm.faults(fields)).containsOnlyKeys("fields[0].key", "fields[1].label", "fields[2].key",
                "fields[3].type", "fields[4].options", "fields[5].max", "fields[6].defaultValue",
                "fields[7].defaultValue", "fields[8].maxLength");
    }

    @Test
    void thirtyFieldsAreTheMost() {
        List<InputField> thirty = IntStream.range(0, 30).mapToObj(i -> text("k" + i, "K")).toList();
        List<InputField> more = IntStream.range(0, 31).mapToObj(i -> text("k" + i, "K")).toList();

        assertThat(InputForm.faults(thirty)).isEmpty();
        assertThat(InputForm.faults(more)).containsOnlyKeys("fields");
    }
}
