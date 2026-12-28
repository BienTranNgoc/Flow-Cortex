package com.flowcortex.film.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ScriptCheckTest {

    @Test
    void whatAMemberTypesIsKeptAsALineOfTheScriptIs() {
        assertThat(ScriptCheck.typed("  [khẽ] Dạ,\n\tcon [cười] đây. ", 240)).isEqualTo("Dạ, con đây.");
        assertThat(ScriptCheck.typed("[thở dài] ", 240)).isEmpty();
        assertThat(ScriptCheck.typed("a".repeat(241), 240)).hasSize(240);
    }

    private static ScriptCheck.Result check(Consumer<ObjectNode> change) {
        ObjectNode script = ScriptAnswers.accepted();
        change.accept(script);
        return ScriptCheck.check(script.toString());
    }

    private static ObjectNode scene(ObjectNode script, int index) {
        return (ObjectNode) script.path("scenes").get(index);
    }

    private static ObjectNode line(ObjectNode script, int scene) {
        return (ObjectNode) scene(script, scene).path("lines").get(0);
    }

    private static ArrayNode list(ObjectNode script, String name) {
        return (ArrayNode) script.path(name);
    }

    private static void extraScenes(ObjectNode script, int total) {
        while (list(script, "scenes").size() < total) {
            ScriptAnswers.scene(list(script, "scenes"), "yard", 4, "girl", "girl", "Dạ.");
        }
    }

    private static void extraLines(ObjectNode script, int extra) {
        for (int i = 0; i < extra; i++) {
            ((ArrayNode) scene(script, 0).path("lines")).addObject().put("speaker", "girl").put("text", "Dạ.");
        }
    }

    @Test
    void aPictureNobodyGaveIsDroppedAndNeverBreaksAScript() {
        for (int number : new int[] {-1, 0, 3, 4, 7}) {
            ObjectNode script = ScriptAnswers.accepted();
            ((ObjectNode) list(script, "characters").get(0)).put("reference", number);
            ((ObjectNode) list(script, "places").get(0)).put("reference", "1");

            ScriptCheck.Result result = ScriptCheck.check(script.toString(), 3);

            assertThat(result.broken()).isEmpty();
            assertThat(result.script().characters()).extracting(Script.Role::reference)
                    .containsExactly(number == 3 ? 3 : null, null);
            assertThat(result.script().places()).extracting(Script.Role::reference).containsOnlyNulls();
        }
    }

    @Test
    void aScriptThatLeavesOutASavedCharacterBreaksARuleThatHoldsNoneOfItsWords() {
        ObjectNode script = ScriptAnswers.accepted();
        ScriptCheck.Saved second = new ScriptCheck.Saved(Set.of(2), Map.of());
        assertThat(ScriptCheck.check(script.toString(), 2, second).broken())
                .singleElement().asString().contains("Picture 2").doesNotContain("girl", "Na");

        ((ObjectNode) list(script, "characters").get(0)).put("reference", 2);
        assertThat(ScriptCheck.check(script.toString(), 2, second).broken()).isEmpty();
        ScriptCheck.Saved kept = new ScriptCheck.Saved(Set.of(), Map.of("girl",
                list(script, "characters").get(0).path("name").asString()));
        assertThat(ScriptCheck.check(script.toString(), 0, kept).broken()).isEmpty();

        // Still a character, but in no scene any more.
        list(script, "scenes").forEach(scene -> ((ObjectNode) scene).putArray("cast").add("gran"));
        assertThat(ScriptCheck.check(script.toString(), 2, second).broken()).hasSize(1);
        assertThat(ScriptCheck.check(script.toString(), 0, kept).broken())
                .singleElement().asString().doesNotContain("girl");
    }

    @Test
    void aSavedPictureDrawsOneCharacterAndNothingElse() {
        ScriptCheck.Saved second = new ScriptCheck.Saved(Set.of(2), Map.of());
        ObjectNode twice = ScriptAnswers.accepted();
        list(twice, "characters").forEach(character -> ((ObjectNode) character).put("reference", 2));
        ObjectNode place = ScriptAnswers.accepted();
        ((ObjectNode) list(place, "characters").get(0)).put("reference", 2);
        ((ObjectNode) list(place, "places").get(0)).put("reference", 2);

        assertThat(ScriptCheck.check(twice.toString(), 2, second).broken()).hasSize(1);
        assertThat(ScriptCheck.check(place.toString(), 2, second).broken()).hasSize(1);
    }

    @Test
    void aReviewerCannotGiveTheIdOfAKeptCharacterToSomebodyElse() {
        ObjectNode script = ScriptAnswers.accepted();
        ObjectNode girl = (ObjectNode) list(script, "characters").get(0);
        ScriptCheck.Saved kept = new ScriptCheck.Saved(Set.of(), Map.of("girl", girl.path("name").asString()));
        girl.put("name", "Somebody else");

        assertThat(ScriptCheck.check(script.toString(), 0, kept).broken())
                .singleElement().asString().doesNotContain("girl", "Somebody");
    }

    @Test
    void aMoodOutsideTheListOrNoneAtAllNeverBreaksAScript() {
        assertThat(check(script -> script.put("mood", "sad")).script().mood()).isEqualTo("sad");
        for (ScriptCheck.Result result : new ScriptCheck.Result[] {check(script -> { }),
                check(script -> script.put("mood", "angry")), check(script -> script.put("mood", 3))}) {
            assertThat(result.broken()).isEmpty();
            assertThat(result.script().mood()).isEqualTo("calm");
        }
    }

    @Test
    void anAnswerInsideTheLimitsIsAccepted() {
        ScriptCheck.Result result = check(script -> { });

        assertThat(result.broken()).isEmpty();
        assertThat(result.script().scenes()).extracting(Script.Scene::seconds).containsExactly(6, 5, 4, 8);
    }

    static Stream<Arguments> accepted() {
        return Stream.of(
                mutation("21 scenes", s -> extraScenes(s, 21)),
                mutation("40 lines", s -> extraLines(s, 36)),
                mutation("summary of 160", s -> scene(s, 0).put("summary", "a".repeat(160))),
                mutation("line of 240", s -> line(s, 0).put("text", "a".repeat(240))),
                mutation("manner of 40", s -> line(s, 0).put("manner", "a".repeat(40))),
                mutation("separate accents counted composed", s -> line(s, 0)
                        .put("text", Normalizer.normalize("ế".repeat(240), Normalizer.Form.NFD))));
    }

    static Stream<Arguments> refused() {
        return Stream.of(
                mutation("no character", s -> list(s, "characters").removeAll()),
                mutation("seven characters", s -> {
                    for (int i = 0; i < 5; i++) {
                        ScriptAnswers.role(list(s, "characters"), "c" + i, "C" + i, "look");
                    }
                }),
                mutation("no place", s -> list(s, "places").removeAll()),
                mutation("nine places", s -> {
                    for (int i = 0; i < 7; i++) {
                        ScriptAnswers.role(list(s, "places"), "p" + i, "P" + i, "look");
                    }
                }),
                mutation("three scenes", s -> list(s, "scenes").remove(3)),
                mutation("22 scenes", s -> extraScenes(s, 22)),
                mutation("no line", s -> list(s, "scenes").forEach(n -> ((ObjectNode) n).putArray("lines"))),
                mutation("41 lines", s -> extraLines(s, 37)),
                mutation("3 seconds", s -> scene(s, 0).put("seconds", 3)),
                mutation("9 seconds", s -> scene(s, 0).put("seconds", 9)),
                mutation("half a second", s -> scene(s, 0).put("seconds", 5.5)),
                mutation("summary of 161", s -> scene(s, 0).put("summary", "a".repeat(161))),
                mutation("line of 241", s -> line(s, 0).put("text", "a".repeat(241))),
                mutation("manner of 41", s -> line(s, 0).put("manner", "a".repeat(41))),
                mutation("empty line", s -> line(s, 0).put("text", " [sighs] ")),
                mutation("unknown time", s -> scene(s, 0).put("time", "dusk")),
                mutation("unknown place", s -> scene(s, 0).put("place", "moon")),
                mutation("unknown speaker", s -> line(s, 0).put("speaker", "cat")),
                mutation("empty cast", s -> scene(s, 0).putArray("cast")),
                mutation("only the narrator on screen", s -> scene(s, 0).putArray("cast").add("narrator")),
                mutation("a narrator as character",
                        s -> ScriptAnswers.role(list(s, "characters"), "narrator", "Người kể", "look")),
                mutation("two characters with one id",
                        s -> ScriptAnswers.role(list(s, "characters"), "girl", "Bé Bi", "look")),
                mutation("no title", s -> s.put("title", " ")));
    }

    private static Arguments mutation(String name, Consumer<ObjectNode> change) {
        return Arguments.of(Named.of(name, change));
    }

    @ParameterizedTest
    @MethodSource("accepted")
    void theLimitsThemselvesAreInside(Consumer<ObjectNode> change) {
        assertThat(check(change).broken()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("refused")
    void anAnswerOutsideTheLimitsNamesTheBrokenRule(Consumer<ObjectNode> change) {
        ScriptCheck.Result result = check(change);

        assertThat(result.broken()).isNotEmpty();
        assertThat(result.script()).isNull();
    }

    @Test
    void aScriptInACodeFenceIsJudgedAsTheBareScript() {
        String fenced = "```json\n" + ScriptAnswers.accepted() + "\n```";

        assertThat(ScriptCheck.check(fenced)).isEqualTo(ScriptCheck.check(ScriptAnswers.accepted().toString()));
    }

    @Test
    void somethingThatIsNoObjectIsRefused() {
        assertThat(ScriptCheck.check("[1]").broken()).isNotEmpty();
        assertThat(ScriptCheck.check("not json").broken()).isNotEmpty();
    }

    @Test
    void aReferenceToNobodyIsDroppedAndTwoEqualNamesStayTwoCharacters() {
        ScriptCheck.Result result = check(s -> {
            ((ArrayNode) scene(s, 0).path("cast")).add("nobody").add("girl");
            ((ObjectNode) list(s, "characters").get(1)).put("name", "Bé\u0000 Na");
        });

        assertThat(result.script().scenes().get(0).cast()).containsExactly("girl");
        assertThat(result.script().characters()).extracting(Script.Role::name).containsExactly("Bé Na", "Bé Na");
    }

    @Test
    void wordsAreOnOneLineWithoutBrackets() {
        ScriptCheck.Result result = check(s -> line(s, 0).put("text", "Con chờ\n  [cười] bà."));

        assertThat(result.script().scenes().get(0).lines().get(0).text()).isEqualTo("Con chờ bà.");
    }
}
