package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class VoicesTest {

    private static final List<Voice> TWO = List.of(new Voice("v1", "a woman", "female"),
            new Voice("v2", "a man", "male"));

    private static Script.Scene scene(String... speakers) {
        List<Script.Line> lines = Arrays.stream(speakers).map(who -> new Script.Line(who, "Dạ.", "")).toList();
        return new Script.Scene("p", 5, "night", "s", List.of("a"), "picture", "motion", lines, null);
    }

    private static Script script(String narratorVoice, Script.Scene... scenes) {
        List<Script.Role> roles = List.of(new Script.Role("a", "A", "look", null),
                new Script.Role("b", "B", "look", null), new Script.Role("c", "C", "look", null));
        return new Script("t", roles, List.of(), narratorVoice, List.of(scenes), List.of(), ScriptRules.CALM);
    }

    @Test
    void threeRolesGetThreeVoices() {
        Script script = ScriptCheck.check(ScriptAnswers.accepted().toString()).script();

        Map<String, String> voices = Voices.assign(script, ScriptAnswers.voices());

        assertThat(voices).containsOnlyKeys("narrator", "girl", "gran").containsEntry("narrator", "v3");
        assertThat(voices.values()).doesNotHaveDuplicates();
    }

    @Test
    void whenTheListRunsOutRolesThatNeverShareASceneShareAVoice() {
        Map<String, String> voices = Voices.assign(script(null, scene("a", "c"), scene("b", "c")), TWO);

        assertThat(voices.get("a")).isEqualTo(voices.get("b")).isNotEqualTo(voices.get("c"));
    }

    @Test
    void everyVoiceIsUsedBeforeOneIsSharedAndAProposalIsKeptWhereItIsFree() {
        Map<String, String> voices = Voices.assign(script("v2", scene("narrator"), scene("a")), TWO);

        assertThat(voices).containsEntry("narrator", "v2").containsEntry("a", "v1");
    }

    @Test
    void aVoiceWithoutIdOrDescriptionIsNotChosen() {
        List<Voice> voices = Voice.usable(List.of(new Voice("v1", " ", "male"), new Voice("", "a man", "male"),
                new Voice("v2", "a man", "male"), new Voice("v3", "a man", "robot")));

        assertThat(voices).extracting(Voice::id).containsExactly("v2");
    }
}
