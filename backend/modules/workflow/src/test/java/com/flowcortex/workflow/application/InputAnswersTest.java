package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.InputField;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InputAnswersTest {

    private static final UUID UPLOAD = UUID.randomUUID();

    static InputField field(String key, String type, boolean required, String defaultValue) {
        return new InputField(key, "Label " + key, null, type, required, defaultValue,
                InputField.SHORT_TEXT.equals(type) ? 5 : null,
                InputField.NUMBER.equals(type) ? BigDecimal.ONE : null,
                InputField.NUMBER.equals(type) ? BigDecimal.TEN : null,
                InputField.CHOICE.equals(type) ? List.of("red", "blue") : List.of());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            short_text, hello,                 hello
            long_text,  a text,                a text
            number,     2.50,                  2.50
            number,     1e1,                   10
            yes_no,     true,                  yes
            yes_no,     Không,                 no
            choice,     red,                   red
            date,       2026-12-31,            2026-12-31
            link,       https://a.example/x?y, https://a.example/x?y
            """)
    void anAnswerIsReadByItsStep(String type, String value, String read) {
        assertThat(InputAnswers.check(List.of(field("a", type, true, null)), Map.of("a", value)).values())
                .containsExactly(Map.entry("a", read));
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            short_text, toolong,                 workflow.form.value.tooLong
            number,     ten,                     workflow.form.value.number
            number,     1e999999999,             workflow.form.value.number
            number,     0.5,                     workflow.form.value.tooSmall
            number,     11,                      workflow.form.value.tooLarge
            yes_no,     maybe,                   workflow.form.value.yesNo
            choice,     green,                   workflow.form.value.choice
            date,       31/12/2026,              workflow.form.value.date
            date,       2026-02-30,              workflow.form.value.date
            link,       javascript:alert(1),     workflow.form.value.link
            link,       https://me:pw@a.example, workflow.form.value.link
            file,       not-an-upload,           workflow.form.value.file
            """)
    void aWrongAnswerIsRefusedWithItsReason(String type, String value, String code) {
        assertThat(InputAnswers.errors(List.of(field("a", type, false, null)), Map.of("a", value)))
                .extractingByKey("values.a").extracting(LocalizedMessage::code).isEqualTo(code);
    }

    @Test
    void everyRefusedFieldIsNamedOnceIncludingOneTheFormDoesNotHave() {
        List<InputField> fields = List.of(field("name", InputField.SHORT_TEXT, true, null),
                field("count", InputField.NUMBER, true, null), field("note", InputField.LONG_TEXT, false, null));

        assertThatThrownBy(() -> InputAnswers.check(fields, Map.of("count", "x", "owner", "me")))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("INPUT_FORM_INVALID");
                    assertThat(refused.getErrors()).containsOnlyKeys("values.name", "values.count", "values.owner");
                });
    }

    @Test
    void aFieldLeftOutTakesItsDefaultAndOneSentBlankStaysEmpty() {
        List<InputField> fields = List.of(field("a", InputField.CHOICE, false, "red"),
                field("b", InputField.CHOICE, true, "blue"));
        Map<String, Object> blank = new HashMap<>();
        blank.put("a", "  ");

        assertThat(InputAnswers.check(fields, Map.of()).values()).containsEntry("a", "red").containsEntry("b", "blue");
        assertThat(InputAnswers.check(fields, blank).values()).containsOnlyKeys("b");
        blank.put("b", null);
        assertThat(InputAnswers.errors(fields, blank)).containsOnlyKeys("values.b");
    }

    @Test
    void theRunInputIsTheOneAnswerOrEveryAnswerUnderItsName() {
        InputField topic = field("topic", InputField.LONG_TEXT, true, null);
        InputField urgent = field("urgent", InputField.YES_NO, false, null);

        assertThat(InputAnswers.check(List.of(topic), Map.of("topic", " tea ")).text()).isEqualTo("tea");
        assertThat(InputAnswers.check(List.of(topic, urgent), Map.of("topic", "tea", "urgent", false)).text())
                .isEqualTo("Label topic: tea\nLabel urgent: no");
        assertThat(InputAnswers.check(List.of(urgent), Map.of()).text()).isNull();
    }

    @Test
    void aFileIsKeptApartAndShownByACleanName() {
        InputAnswers answers = InputAnswers.check(List.of(field("doc", InputField.FILE, true, null)),
                Map.of("doc", Map.of("uploadId", UPLOAD.toString(), "name", "../a\u202Eb\n.pdf")));

        assertThat(answers.uploads()).containsExactly(new InputAnswers.Upload("doc", UPLOAD, "..ab.pdf"));
        assertThat(answers.text()).isEqualTo("Label doc: ..ab.pdf");
    }

    @Test
    void storedAnswersAreAJsonObjectAndAnythingElseCountsAsNotFilledIn() {
        List<InputField> fields = List.of(field("a", InputField.LONG_TEXT, false, null));

        assertThat(InputAnswers.check(fields, "{\"a\":\"x\"}").values()).containsEntry("a", "x");
        for (String text : new String[] {null, "", "plain text", "[1]", "{broken"}) {
            assertThatThrownBy(() -> InputAnswers.check(fields, text))
                    .isInstanceOf(UnprocessableEntityException.class);
        }
    }

    /** Each field takes the longest answer there is, so eleven of them pass the longest stored text. */
    static List<InputField> longFields(int count) {
        return IntStream.range(0, count).mapToObj(n -> field("f" + n, InputField.LONG_TEXT, false, null)).toList();
    }

    static Map<String, Object> longAnswers(List<InputField> fields) {
        return fields.stream().collect(Collectors.toMap(InputField::key, f -> "x".repeat(InputForm.MAX_LONG_TEXT)));
    }

    @Test
    void answersWhoseStoredTextIsTooLongAreRefusedAtOneField() {
        List<InputField> nine = longFields(9);
        List<InputField> eleven = longFields(11);

        assertThat(InputAnswers.errors(nine, longAnswers(nine))).isEmpty();
        assertThat(InputAnswers.errors(eleven, longAnswers(eleven))).hasSize(1).values().first()
                .extracting(LocalizedMessage::code).isEqualTo("workflow.form.tooLong");
    }

    @Test
    void quotesAndDefaultsCountTowardsTheStoredText() {
        List<InputField> six = longFields(6);
        Map<String, Object> quotes = six.stream()
                .collect(Collectors.toMap(InputField::key, f -> "\"".repeat(InputForm.MAX_LONG_TEXT)));
        List<InputField> defaults = IntStream.range(0, 11).mapToObj(n -> field("f" + n, InputField.LONG_TEXT, false,
                "x".repeat(InputForm.MAX_LONG_TEXT))).toList();

        assertThat(InputAnswers.errors(six, quotes)).hasSize(1);
        assertThat(InputAnswers.errors(defaults, Map.of())).hasSize(1);
    }

    @Test
    void textThatTheDatabaseCannotHoldIsRefused() {
        List<InputField> fields = List.of(field("a", InputField.LONG_TEXT, false, null));

        assertThat(InputAnswers.errors(fields, Map.of("a", "x\u0000"))).containsOnlyKeys("values.a");
        assertThat(InputAnswers.errors(fields, Map.of("a", "x\uD800"))).containsOnlyKeys("values.a");
        assertThat(InputAnswers.errors(fields, Map.of("a", "x😀"))).isEmpty();
    }
}
