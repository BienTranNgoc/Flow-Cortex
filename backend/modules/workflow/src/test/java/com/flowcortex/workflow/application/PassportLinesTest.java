package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.application.PassportLines.Line;
import com.flowcortex.workflow.application.PassportLines.Origin;
import java.text.Normalizer;
import org.junit.jupiter.api.Test;

/** Every line of a dub is counted once, by who decided its words. */
class PassportLinesTest {

    private static final String NONE_REWORDED = "{\"voiced\":7,\"reworded\":[]}";

    private final ObjectMapper json = new ObjectMapper();

    /** A segment list with one line per text, indexed from 1. */
    private String segments(String... texts) {
        ObjectNode root = json.createObjectNode();
        ArrayNode list = root.putArray("segments");
        for (int i = 0; i < texts.length; i++) {
            list.addObject().put("index", i + 1).put("startMs", i * 1000).put("endMs", i * 1000 + 900)
                    .put("zh", "中文" + (i + 1)).put("vi", texts[i]);
        }
        return root.toString();
    }

    private PassportLines lines(String draft, String approved, String voiceOutput) {
        PassportLines lines = PassportLines.of(json, draft, approved, voiceOutput, false);
        assertThat(lines.kept() + lines.edited() + (lines.shortened() == null ? 0 : lines.shortened()))
                .isEqualTo(lines.total()).isEqualTo(lines.lines().size());
        return lines;
    }

    @Test
    void twoOfSevenLinesChangedByThePersonAreEditedAndTheRestKept() {
        PassportLines lines = lines(segments("a", "b", "c", "d", "e", "f", "g"),
                segments("a", "B", "c", "d", "e", "F", "g"), NONE_REWORDED);

        assertThat(lines.total()).isEqualTo(7);
        assertThat(lines.kept()).isEqualTo(5);
        assertThat(lines.edited()).isEqualTo(2);
        assertThat(lines.shortened()).isZero();
        assertThat(lines.lines().get(1)).isEqualTo(new Line(2, 1000, 1900, "中文2", "b", "B", null, Origin.EDITED));
        assertThat(lines.lines().get(2)).isEqualTo(new Line(3, 2000, 2900, "中文3", "c", "c", null, Origin.KEPT));
    }

    @Test
    void aRestoredDraftIsKeptWhateverTheReviewFlagSays() {
        String approved = "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":900,\"zh\":\"中文1\",\"vi\":\"a\","
                + "\"edited\":true}]}";

        assertThat(lines(segments("a"), approved, NONE_REWORDED).kept()).isEqualTo(1);
    }

    @Test
    void aLineDraftedWithARememberedWordingIsKeptAndDoesNotNameIt() throws Exception {
        String draft = "{\"segments\":[{\"index\":1,\"startMs\":0,\"endMs\":900,\"zh\":\"中文1\",\"vi\":\"a\","
                + "\"rules\":[{\"zh\":\"中文\",\"vi\":\"remembered\"}]}]}";

        PassportLines lines = lines(draft, segments("a"), NONE_REWORDED);

        assertThat(lines.edited()).isZero();
        assertThat(lines.kept()).isEqualTo(1);
        assertThat(json.writeValueAsString(lines)).doesNotContain("remembered", "rules");
    }

    @Test
    void spacesAtBothEndsAndTheUnicodeFormOfTheMarksAreNoEdit() {
        String composed = Normalizer.normalize("Tiếng Việt rất đẹp", Normalizer.Form.NFC);
        String decomposed = Normalizer.normalize(composed, Normalizer.Form.NFD);
        assertThat(decomposed).isNotEqualTo(composed);

        PassportLines lines = lines(segments(composed, decomposed, "Xin chào"),
                segments(decomposed, composed, "  Xin chào "), NONE_REWORDED);

        assertThat(lines.kept()).isEqualTo(3);
    }

    @Test
    void aLineThePersonEmptiedIsEdited() {
        PassportLines lines = lines(segments("Xin chào"), segments(""), "{\"voiced\":0,\"reworded\":[]}");

        assertThat(lines.edited()).isEqualTo(1);
        assertThat(lines.lines().getFirst().approved()).isEmpty();
    }

    @Test
    void anUneditedLineTheVoiceStepRewordedIsShortenedAndKeepsBothTexts() {
        PassportLines lines = lines(segments("một câu dài", "b"), segments("một câu dài", "B"),
                "{\"voiced\":2,\"reworded\":[{\"index\":1,\"vi\":\"câu ngắn\"}]}");

        assertThat(lines.kept()).isZero();
        assertThat(lines.edited()).isEqualTo(1);
        assertThat(lines.shortened()).isEqualTo(1);
        assertThat(lines.lines().getFirst()).isEqualTo(
                new Line(1, 0, 900, "中文1", "một câu dài", "một câu dài", "câu ngắn", Origin.SHORTENED));
    }

    @Test
    void aMissingRecordOfShorteningIsUnknownExceptInASalesRunWhereItMeansNone() {
        String voiceOutput = "{\"voiced\":2}";

        assertThat(lines(segments("a", "b"), segments("a", "B"), voiceOutput).shortened()).isNull();
        assertThat(PassportLines.of(json, segments("a", "b"), segments("a", "B"), voiceOutput, true).shortened())
                .isZero();
    }
}
