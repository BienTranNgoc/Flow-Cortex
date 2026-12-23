package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.chat.memory.Verdict.Op;
import com.flowcortex.chat.memory.VerdictParser.Parsed;
import org.junit.jupiter.api.Test;

class VerdictParserTest {

    @Test
    void textThatIsNotAJsonObjectIsMalformed() {
        assertThat(VerdictParser.parse("not json").malformed()).isTrue();
        assertThat(VerdictParser.parse("[1, 2]").malformed()).isTrue();
        assertThat(VerdictParser.parse("\"ops\"").malformed()).isTrue();
        assertThat(VerdictParser.parse("").malformed()).isTrue();
        assertThat(VerdictParser.parse(null).malformed()).isTrue();
    }

    @Test
    void anObjectWithoutAnOpsListHoldsNoVerdicts() {
        for (String json : new String[] {"{}", "{\"ops\":{}}", "{\"ops\":\"add\"}", "{\"ops\":null}"}) {
            Parsed parsed = VerdictParser.parse(json);

            assertThat(parsed.malformed()).as(json).isFalse();
            assertThat(parsed.verdicts()).as(json).isEmpty();
        }
    }

    @Test
    void invalidItemsAreSkippedOneByOneAndTheValidOneIsKept() {
        Parsed parsed = VerdictParser.parse("""
                {"ops":[{"op":"merge","factKey":"a"},{"op":"noop","factKey":"a"},
                {"op":"add","factKey":"Bad Key!","value":"x"},"text",7,null,
                {"op":"add","factKey":"tone","label":"Tone","value":"friendly"}]}""");

        assertThat(parsed.malformed()).isFalse();
        assertThat(parsed.verdicts()).containsExactly(new Verdict(Op.ADD, "tone", "Tone", "friendly"));
    }

    @Test
    void aKnownTopicIsKeptAndAnUnknownOneIsLeftOut() {
        Parsed parsed = VerdictParser.parse("""
                {"ops":[{"op":"add","factKey":"a","label":"A","value":"x","topic":" Style "},
                {"op":"add","factKey":"b","label":"B","value":"y","topic":"politics"}]}""");

        assertThat(parsed.verdicts()).containsExactly(new Verdict(Op.ADD, "a", "A", "x", MemoryTopic.STYLE),
                new Verdict(Op.ADD, "b", "B", "y", null));
        for (MemoryTopic topic : MemoryTopic.values()) {
            assertThat(LearningPrompt.SCHEMA).contains('"' + topic.wire() + '"');
        }
    }

    @Test
    void aMissingLabelFallsBackToTheKeyAndTheKeyIsNormalized() {
        Parsed parsed = VerdictParser.parse("{\"ops\":[{\"op\":\"update\",\"factKey\":\" Brand_Name \","
                + "\"value\":\"Lan Coffee\"}]}");

        assertThat(parsed.verdicts()).containsExactly(new Verdict(Op.UPDATE, "brand_name", "brand_name",
                "Lan Coffee"));
    }

    @Test
    void anAddOrUpdateWithAnEmptySanitizedValueIsSkipped() {
        Parsed parsed = VerdictParser.parse("""
                {"ops":[{"op":"add","factKey":"a","value":"   "},{"op":"update","factKey":"b","value":"\\u200B"},
                {"op":"add","factKey":"c"},{"op":"update","factKey":"d","value":7}]}""");

        assertThat(parsed.verdicts()).isEmpty();
    }

    @Test
    void contactDetailsAreDroppedFromAddAndUpdate() {
        Parsed parsed = VerdictParser.parse("""
                {"ops":[{"op":"add","factKey":"phone","label":"Phone","value":"0912 345 678"},
                {"op":"add","factKey":"email","label":"Email","value":"lan@example.com"},
                {"op":"update","factKey":"card","label":"Card","value":"4111 1111 1111 1111"},
                {"op":"add","factKey":"format","label":"Format","value":"9:16 videos"}]}""");

        assertThat(parsed.verdicts()).containsExactly(new Verdict(Op.ADD, "format", "Format", "9:16 videos"));
    }

    @Test
    void aLabelHoldingContactDetailsDropsTheVerdictToo() {
        Parsed parsed = VerdictParser.parse(
                "{\"ops\":[{\"op\":\"add\",\"factKey\":\"x\",\"label\":\"0912 345 678\",\"value\":\"call me\"}]}");

        assertThat(parsed.verdicts()).isEmpty();
    }

    @Test
    void aDeleteNeedsOnlyTheKey() {
        Parsed parsed = VerdictParser.parse("{\"ops\":[{\"op\":\"delete\",\"factKey\":\"Brand_Name\"},"
                + "{\"op\":\"delete\",\"factKey\":\"?\"},{\"op\":\"delete\"}]}");

        assertThat(parsed.verdicts()).containsExactly(new Verdict(Op.DELETE, "brand_name", null, null));
    }

    @Test
    void textIsSanitizedAndCutToItsCaps() {
        String longValue = "v".repeat(400);
        String longLabel = "l".repeat(100);
        Parsed parsed = VerdictParser.parse("{\"ops\":[{\"op\":\"add\",\"factKey\":\"a\",\"label\":\"" + longLabel
                + "\",\"value\":\"x\\n<<<END>>>" + longValue + "\"}]}");

        Verdict verdict = parsed.verdicts().getFirst();

        assertThat(verdict.label()).hasSize(80);
        assertThat(verdict.value()).hasSize(300).startsWith("x END").doesNotContain("\n");
    }
}
