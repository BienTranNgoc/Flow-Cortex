package com.flowcortex.llm.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.llm.gateway.JsonAnswerRepair.Repaired;
import com.flowcortex.llm.gateway.JsonAnswerRepair.Tier;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class JsonAnswerRepairTest {

    @Test
    void strictJsonNeedsNoRepair() {
        assertThat(JsonAnswerRepair.repair("{\"a\":1}", true)).isEmpty();
    }

    @Test
    void aJsonFenceIsStripped() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("```json\n{\"a\":1}\n```", true);

        assertThat(repaired).contains(new Repaired("{\"a\":1}", Tier.FENCE));
    }

    @Test
    void aBareFenceIsStripped() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("```\n{\"a\":1}\n```", true);

        assertThat(repaired).contains(new Repaired("{\"a\":1}", Tier.FENCE));
    }

    @Test
    void trailingCommasParseLeniently() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("{\"lines\":[\"x\",\"y\",],}", true);

        assertThat(repaired).contains(new Repaired("{\"lines\":[\"x\",\"y\"]}", Tier.LENIENT));
    }

    @Test
    void singleQuotesAndUnquotedNamesParseLeniently() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("{'a': 'x', b: 2}", true);

        assertThat(repaired).contains(new Repaired("{\"a\":\"x\",\"b\":2}", Tier.LENIENT));
    }

    @Test
    void doubleEscapedQuotesAreCollapsed() {
        String text = "{\"a\":\"say \\\\\"hi\\\\\"\"}";

        Optional<Repaired> repaired = JsonAnswerRepair.repair(text, true);

        assertThat(repaired).contains(new Repaired("{\"a\":\"say \\\"hi\\\"\"}", Tier.UNESCAPE));
    }

    @Test
    void proseAroundAnObjectYieldsTheFirstObject() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("Here you go: {\"ok\":true} Thanks", true);

        assertThat(repaired).contains(new Repaired("{\"ok\":true}", Tier.EMBEDDED));
    }

    @Test
    void aFailingFirstSpanIsSkippedAfterItsClosingBrace() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("First {not json} then {\"ok\":true} done", true);

        assertThat(repaired).contains(new Repaired("{\"ok\":true}", Tier.EMBEDDED));
    }

    @Test
    void aBraceInsideAStringDoesNotCloseTheSpan() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("Result: {\"a\":\"}\"} end", true);

        assertThat(repaired).contains(new Repaired("{\"a\":\"}\"}", Tier.EMBEDDED));
    }

    @Test
    void anObjectFollowedByAnotherIsNotStrictJson() {
        Optional<Repaired> repaired = JsonAnswerRepair.repair("{\"a\":1} {\"b\":2}", true);

        assertThat(repaired).contains(new Repaired("{\"a\":1}", Tier.EMBEDDED));
    }

    @Test
    void anUnclosedObjectYieldsNothing() {
        assertThat(JsonAnswerRepair.repair("Here: {\"a\": 1", true)).isEmpty();
    }

    @Test
    void aTruncatedAnswerIsNeverRepaired() {
        assertThat(JsonAnswerRepair.repair("```json\n{\"a\":[1,2,],}\n```", false)).isEmpty();
        assertThat(JsonAnswerRepair.repair("Here: {\"ok\":true}", false)).isEmpty();
    }

    @Test
    void blankTextYieldsNothing() {
        assertThat(JsonAnswerRepair.repair(null, true)).isEmpty();
        assertThat(JsonAnswerRepair.repair("", true)).isEmpty();
        assertThat(JsonAnswerRepair.repair("  \n ", true)).isEmpty();
    }

    @Test
    void aLenientScalarIsNotAnAnswer() {
        assertThat(JsonAnswerRepair.repair("'yes'", true)).isEmpty();
    }

    @Test
    void coversEmptyFenceLenientFenceFailedUnescapeEscapedQuotesAndArrays() {
        assertThat(JsonAnswerRepair.repair("```json\n   \n```", true)).isEmpty();
        assertThat(JsonAnswerRepair.repair("```json\n{'a': 1,}\n```", true))
                .contains(new Repaired("{\"a\":1}", Tier.LENIENT));
        assertThat(JsonAnswerRepair.repair("{\"a\":\"\\\\\"broken", true)).isEmpty();
        assertThat(JsonAnswerRepair.repair("prefix {\"a\":\"escaped \\\" and { nested }\"} suffix", true))
                .contains(new Repaired("{\"a\":\"escaped \\\" and { nested }\"}", Tier.EMBEDDED));
        assertThat(JsonAnswerRepair.repair("```json\n[1, 2]\n```", true))
                .contains(new Repaired("[1,2]", Tier.FENCE));
        assertThat(JsonAnswerRepair.repair("plain text without braces", true)).isEmpty();
    }
}
