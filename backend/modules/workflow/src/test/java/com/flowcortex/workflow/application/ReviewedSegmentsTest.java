package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.EnglishBundle.english;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.UnprocessableEntityException;
import java.text.Normalizer;
import org.assertj.core.api.ThrowingConsumer;
import org.junit.jupiter.api.Test;

/** What a segment review accepts from the member, and the document it hands on. */
class ReviewedSegmentsTest {

    private static final double CHARS_PER_SECOND = 13;

    /** Each line lasts 2 s, so its limit is 26 characters; the third is already over twice that. */
    private static final String UNTOUCHED_LONG = "a".repeat(60);
    private static final String ORIGINAL = document(
            line(1, 0, 2000, "你好", "Xin chào"),
            line(2, 2000, 4000, "再见", "Tạm biệt"),
            line(3, 4000, 6000, "谢谢", UNTOUCHED_LONG));

    private static String document(String... lines) {
        return "{\"segments\":[" + String.join(",", lines) + "]}";
    }

    private static String line(int index, long startMs, long endMs, String zh, String vi) {
        return "{\"index\":" + index + ",\"startMs\":" + startMs + ",\"endMs\":" + endMs + ",\"zh\":\"" + zh
                + "\",\"vi\":\"" + vi + "\"}";
    }

    private static String marked(String line, boolean edited) {
        return line.substring(0, line.length() - 1) + ",\"edited\":" + edited + "}";
    }

    private static String approve(String original, String reviewed) {
        return ReviewedSegments.of(original).orElseThrow().approved(reviewed, CHARS_PER_SECOND);
    }

    /** {@link #ORIGINAL} with the second line's text replaced. */
    private static String secondLine(String vi) {
        return ORIGINAL.replace("Tạm biệt", vi);
    }

    @Test
    void oneChangedLineKeepsEveryLineAndMarksOnlyThatOne() {
        assertThat(approve(ORIGINAL, secondLine("Hẹn gặp lại"))).isEqualTo(document(
                marked(line(1, 0, 2000, "你好", "Xin chào"), false),
                marked(line(2, 2000, 4000, "再见", "Hẹn gặp lại"), true),
                marked(line(3, 4000, 6000, "谢谢", UNTOUCHED_LONG), false)));
    }

    @Test
    void aForgedEditedMarkIsReplacedByTheServersOwn() {
        String reviewed = document(
                marked(line(1, 0, 2000, "你好", "Xin chào"), true),
                marked(line(2, 2000, 4000, "再见", "Hẹn gặp lại"), false),
                line(3, 4000, 6000, "谢谢", UNTOUCHED_LONG));

        assertThat(approve(ORIGINAL, reviewed)).isEqualTo(approve(ORIGINAL, secondLine("Hẹn gặp lại")));
    }

    @Test
    void aMissingOrAddedLineIsRefusedNamingTheList() {
        assertThatThrownBy(() -> approve(ORIGINAL, document(line(1, 0, 2000, "你好", "Xin chào"))))
                .satisfies(refused("segments", "The lines do not match the lines of this video. "
                        + "Reload the page and try again."));
        assertThatThrownBy(() -> approve(ORIGINAL, document(line(1, 0, 2000, "你好", "Xin chào"),
                line(2, 2000, 4000, "再见", "Tạm biệt"), line(3, 4000, 6000, "谢谢", UNTOUCHED_LONG),
                line(4, 6000, 8000, "好", "Tốt")))).satisfies(refused("segments"));
    }

    @Test
    void contentThatIsNoLongerASegmentListIsRefusedNamingTheList() {
        for (String reviewed : new String[] {"free text", "{\"segments\":\"x\"}", "{}", "42", ORIGINAL + " more"}) {
            assertThatThrownBy(() -> approve(ORIGINAL, reviewed)).satisfies(refused("segments"));
        }
    }

    @Test
    void aChangedTimeIndexOrChineseTextIsRefusedNamingTheLine() {
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("\"endMs\":6000", "\"endMs\":6500")))
                .satisfies(refused("segments[2]", "Only the Vietnamese text of a line can be changed. "
                        + "Reload the page and try again."));
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("\"endMs\":6000", "\"endMs\":4000")))
                .satisfies(refused("segments[2]"));
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("\"startMs\":2000", "\"startMs\":1900")))
                .satisfies(refused("segments[1]"));
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("\"index\":2", "\"index\":1")))
                .satisfies(refused("segments[1]"));
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("你好", "您好")))
                .satisfies(refused("segments[0]"));
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace(line(1, 0, 2000, "你好", "Xin chào"), "\"x\"")))
                .satisfies(refused("segments[0]"));
    }

    @Test
    void aLineWithoutTextIsRefusedNamingItsText() {
        assertThatThrownBy(() -> approve(ORIGINAL, ORIGINAL.replace("\"Tạm biệt\"", "null")))
                .satisfies(refused("segments[1].vi"));
    }

    @Test
    void aChangedLineMayRunToTwiceItsLimitAndNoFurther() {
        assertThat(approve(ORIGINAL, secondLine("b".repeat(52)))).contains("b".repeat(52));

        assertThatThrownBy(() -> approve(ORIGINAL, secondLine("b".repeat(53))))
                .satisfies(refused("segments[1].vi",
                        "This line is too long for its time. Keep it to 52 characters or fewer."));
    }

    @Test
    void anUntouchedLineIsNeverRefusedForItsLength() {
        assertThat(approve(ORIGINAL, ORIGINAL)).contains(UNTOUCHED_LONG).doesNotContain("\"edited\":true");
    }

    @Test
    void anEmptiedLineIsAcceptedAndMarked() {
        assertThat(approve(ORIGINAL, secondLine("")))
                .contains(marked(line(2, 2000, 4000, "再见", ""), true));
    }

    @Test
    void theSameTextInDecomposedFormIsNotAnEditAndAChangedOneIsStoredComposed() {
        String same = Normalizer.normalize("Tạm biệt", Normalizer.Form.NFD);
        assertThat(same).isNotEqualTo("Tạm biệt");
        assertThat(approve(ORIGINAL, secondLine(same))).isEqualTo(approve(ORIGINAL, ORIGINAL));

        String changed = Normalizer.normalize("Hẹn gặp lại", Normalizer.Form.NFD);
        assertThat(approve(ORIGINAL, secondLine(changed))).isEqualTo(approve(ORIGINAL, secondLine("Hẹn gặp lại")));
    }

    @Test
    void theResultKeepsTheShapeAndTheOtherFieldsOfTheServersDocument() {
        String own = "{\"model\":\"m\",\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":2000,\"zh\":\"你好\","
                + "\"vi\":\"Chào\",\"speaker\":\"A\"}]}";
        String sent = "[" + line(1, 0, 2000, "你好", "Xin chào") + "]";

        assertThat(approve(own, sent)).isEqualTo("{\"model\":\"m\",\"segments\":[{\"index\":1,\"startMs\":0,"
                + "\"endMs\":2000,\"zh\":\"你好\",\"vi\":\"Xin chào\",\"speaker\":\"A\",\"edited\":true}]}");
        assertThat(approve("[" + line(1, 0, 2000, "你好", "Chào") + "]", document(line(1, 0, 2000, "你好", "Xin chào"))))
                .isEqualTo("[" + marked(line(1, 0, 2000, "你好", "Xin chào"), true) + "]");
    }

    @Test
    void contentThatIsNotAValidSegmentListIsNotASegmentReview() {
        String good = line(1, 0, 2000, "你好", "Xin chào");
        for (String content : new String[] {
                "hello", "", "42", "null", "{\"ideas\":[{\"title\":\"A\"},{\"title\":\"B\"}]}",
                document(),
                document(good, line(1, 2000, 4000, "再见", "Tạm biệt")),
                document(good, line(2, 4000, 4000, "再见", "Tạm biệt")),
                document(good, "{\"index\":2,\"startMs\":2000,\"endMs\":4000,\"vi\":\"Tạm biệt\"}"),
                document(good, "{\"index\":2,\"startMs\":2000,\"endMs\":4000,\"zh\":\"再见\"}"),
                document(good, "{\"index\":2.5,\"startMs\":2000,\"endMs\":4000,\"zh\":\"再见\",\"vi\":\"\"}"),
                document(good) + " more words"}) {
            assertThat(ReviewedSegments.of(content)).as(content).isEmpty();
        }
        assertThat(ReviewedSegments.of(null)).isEmpty();
        assertThat(ReviewedSegments.of(document(line(1, 0, 2000, "", "")))).isPresent();
    }

    @Test
    void aLineEditedInAnEarlierReviewStaysMarked() {
        String first = marked(line(1, 0, 2000, "你好", "Xin chào"), true);
        String second = marked(line(2, 2000, 4000, "再见", "Tạm biệt"), false);

        assertThat(approve(document(first, second), document(first, line(2, 2000, 4000, "再见", "Hẹn gặp lại"))))
                .isEqualTo(document(first, marked(line(2, 2000, 4000, "再见", "Hẹn gặp lại"), true)));
    }

    private static ThrowingConsumer<Throwable> refused(String field) {
        return e -> assertThat(e).isInstanceOfSatisfying(UnprocessableEntityException.class,
                refusal -> assertThat(refusal.getErrors()).containsOnlyKeys(field));
    }

    private static ThrowingConsumer<Throwable> refused(String field, String reason) {
        return e -> {
            refused(field).accept(e);
            assertThat(english(((UnprocessableEntityException) e).getErrors().get(field))).isEqualTo(reason);
        };
    }
}
