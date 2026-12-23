package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/** The {@code fixed.text} and {@code text.validate} steps. */
class TextStepExecutorsTest {

    private final FixedTextStepExecutor fixed = new FixedTextStepExecutor();
    private final TextValidateStepExecutor validate = new TextValidateStepExecutor();

    private static StepContext context(String type, String input, String config) {
        return new StepContext(UUID.randomUUID(), UUID.randomUUID(), 2, type, (short) 1, input, config, null);
    }

    private String check(String input, String config) {
        return validate.execute(context("text.validate", input, config));
    }

    private static String saveFault(String type, String config) {
        String fault = StepConfigRules.fault(type, config);
        return fault != null ? fault : StepConfigRules.schemaFault(type, config, StepParamSchemas::schemaOf);
    }

    @Test
    void fixedTextReturnsItsOwnTextWhateverTheInput() {
        assertThat(fixed.execute(context("fixed.text", "ignored", "{\"text\":\"Xin chào\\n{step:1}\"}")))
                .isEqualTo("Xin chào\n{step:1}");
    }

    @Test
    void fixedTextRefusesAMissingABlankAndATooLongText() {
        assertThat(saveFault("fixed.text", null)).isEqualTo("text: REQUIRED");
        assertThat(saveFault("fixed.text", "{\"text\":\"  \"}")).isEqualTo("text must not be blank");
        assertThat(saveFault("fixed.text", "{\"text\":\"" + "a".repeat(32_001) + "\"}")).contains("TOO_LONG");
        assertThatThrownBy(() -> fixed.execute(context("fixed.text", "x", "{}")))
                .isInstanceOfSatisfying(StepFailedException.class,
                        e -> assertThat(e.code()).isEqualTo("step_config_invalid"));
    }

    @Test
    void aTextThatPassesEveryCheckGoesOnUnchanged() {
        String config = "{\"minLength\":5,\"maxLength\":40,\"required\":[\"giảm giá\"],\"forbidden\":[\"an\"],"
                + "\"pattern\":\"#\\\\w+\"}";

        assertThat(check("Bánh ngon, GIẢM GIÁ hôm nay #sale", config)).isEqualTo("Bánh ngon, GIẢM GIÁ hôm nay #sale");
    }

    @Test
    void theTextOfAnAiAnswerIsWhatIsChecked() {
        assertThat(check("{\"text\":\"hello\",\"model\":\"m\"}", "{\"maxLength\":5}")).isEqualTo("hello");
    }

    @Test
    void everyFailedCheckIsNamedOnItsOwnLine() {
        assertThatThrownBy(() -> check("an apple", "{\"minLength\":10,\"required\":[\"pear\",\"fig\"],"
                + "\"forbidden\":[\"An\"],\"pattern\":\"\\\\d\"}"))
                .isInstanceOfSatisfying(StepFailedException.class, e -> {
                    assertThat(e.code()).isEqualTo("text_validation_failed");
                    assertThat(e.getMessage()).isEqualTo("Too short: 8 of at least 10 characters.\n"
                            + "Missing words: pear, fig.\nForbidden words: An.\nPattern not matched.");
                });
    }

    @Test
    void lengthCountsCodePointsAndADecomposedWordIsFound() {
        assertThat(check("😀😀", "{\"maxLength\":2}")).isEqualTo("😀😀");
        assertThat(check("gia\u0309m", "{\"required\":[\"giảm\"]}")).isEqualTo("gia\u0309m");
    }

    private static String pattern(String expression) {
        return new ObjectMapper().createObjectNode().put("pattern", expression).toString();
    }

    @Test
    void aPatternThatWouldBacktrackForeverAnswersAtOnce() {
        for (String expression : List.of("\\z" + "(?:a?|b?)".repeat(45) + "c", "^(a|aa)+$")) {
            assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                    assertThatThrownBy(() -> check("a".repeat(5_000) + "!", pattern(expression)))
                            .isInstanceOfSatisfying(StepFailedException.class,
                                    e -> assertThat(e.code()).isEqualTo("text_validation_failed")));
        }
    }

    /** The search of this pattern ran for hours: at the end of the text it reads no character, so no clock was read. */
    @Test
    void aSavedPatternThatNeedsBacktrackingNeverRuns() {
        assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                assertThatThrownBy(() -> check("hello world", pattern("\\z" + "(?:a?|b?)".repeat(45) + "(?=c)")))
                        .isInstanceOfSatisfying(StepFailedException.class,
                                e -> assertThat(e.code()).isEqualTo("step_config_invalid")));
    }

    @Test
    void aPatternThatNeedsBacktrackingIsRefusedAtSave() {
        for (String expression : List.of("\\z(?:a?|b?){45}(?=c)", "(?<!a)b", "(a)\\1", "a++", "(?>a)b")) {
            assertThat(saveFault("text.validate", pattern(expression))).as(expression)
                    .contains("look-around", "back-references");
        }
    }

    /** RE2 writes counted repeats out before it runs, so these would fill the memory when the step is saved. */
    @Test
    void aPatternWhoseRepeatsMultiplyIsRefusedAtSave() {
        for (String expression : List.of("((a{1000}){1000}){1000}", "((a{1000})\\Q\\E{1000})\\Q\\E{1000}",
                "((a{0,1000}){1000,}){0,1000}")) {
            assertThat(saveFault("text.validate", pattern(expression))).as(expression).contains("repeats too much");
        }
        for (String expression : List.of("^\\d{4}-\\d{2}-\\d{2}$", "^.{1,300}\\n.{1,1000}$", "(?:\\S+\\s+){20,100}")) {
            assertThat(saveFault("text.validate", pattern(expression))).as(expression).isNull();
        }
    }

    @Test
    void theLargestPatternOnTheLongestTextStopsInTime() {
        String text = "a".repeat(TextCheck.MAX_LENGTH);
        for (String expression : List.of("(?:a?a?a?a?){500}b", "(?:(?:a?){50}){9}b", "a{0,1000}a{1000}b")) {
            assertThat(saveFault("text.validate", pattern(expression))).as(expression).isNull();
            assertTimeoutPreemptively(Duration.ofSeconds(15), () -> assertThatThrownBy(
                    () -> check(text, pattern(expression))).isInstanceOfSatisfying(StepFailedException.class,
                            e -> assertThat(e.code()).isIn("text_pattern_too_slow", "text_validation_failed")));
        }
    }

    @Test
    void aSearchPastItsTimeStopsWithItsOwnException() {
        TextCheck check = TextCheck.from(WorkStepConfig.parse(pattern("b$")));
        AtomicLong clock = new AtomicLong();

        assertThatThrownBy(() -> check.problems("a".repeat(100), () -> clock.addAndGet(50_000_000)))
                .isInstanceOf(TextCheck.PatternTooSlowException.class);
    }

    @Test
    void aTextOverTheLongestLengthFailsOnThatAlone() {
        assertThatThrownBy(() -> check("a".repeat(TextCheck.MAX_LENGTH + 1), "{\"required\":[\"pear\"]}"))
                .isInstanceOfSatisfying(StepFailedException.class, e -> assertThat(e.getMessage())
                        .isEqualTo("Too long: 200001 of at most 200000 characters."));
    }

    @Test
    void aCheckThatCannotRunIsRefusedAtSave() {
        assertThat(saveFault("text.validate", null)).startsWith("set at least one of");
        assertThat(saveFault("text.validate", "{\"minLength\":9,\"maxLength\":3}")).contains("must not be above");
        assertThat(saveFault("text.validate", "{\"pattern\":\"(\"}")).contains("not a valid regular expression");
        assertThat(saveFault("text.validate", "{\"required\":[3]}")).contains("single-line texts");
        assertThat(saveFault("text.validate", "{\"maxLength\":3,\"other\":1}")).isEqualTo("other: UNKNOWN_KEY");
        assertThat(saveFault("text.validate", "{\"maxLength\":3}")).isNull();
    }
}
