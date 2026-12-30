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

    /** So many characters or places in all, the further ones in no scene. */
    private static void extraRoles(ObjectNode script, String kind, int total) {
        ArrayNode roles = list(script, kind);
        while (roles.size() < total) {
            ScriptAnswers.role(roles, "extra" + roles.size(), "Extra " + roles.size(), "look");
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
                mutation("six characters", s -> extraRoles(s, "characters", 6)),
                mutation("eight places", s -> extraRoles(s, "places", 8)),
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
                mutation("no summary", s -> scene(s, 0).remove("summary")),
                mutation("a list where a text belongs", s -> scene(s, 0).putArray("summary").add("A summary")),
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

    static Stream<Arguments> counted() {
        return Stream.of(
                refused("seven characters", s -> extraRoles(s, "characters", 7), "1 to 6 characters, not 7"),
                refused("nine places", s -> extraRoles(s, "places", 9), "1 to 8 places, not 9"),
                refused("22 scenes", s -> extraScenes(s, 22), "4 to 21 scenes, not 22"),
                refused("41 lines", s -> extraLines(s, 37), "1 to 40 lines, not 41"));
    }

    @ParameterizedTest
    @MethodSource("counted")
    void aRefusalNamesTheLimitAndTheCountFound(Consumer<ObjectNode> change, String[] rules) {
        assertThat(check(change).broken()).singleElement().asString().contains(rules);
    }

    @Test
    void ofWhatWasLeftOutTheFirstTenAreKept() {
        ScriptCheck.Result result = check(s -> {
            for (int i = 1; i <= 11; i++) {
                list(s, "leftOut").add("claim " + i);
            }
        });

        assertThat(result.broken()).isEmpty();
        assertThat(result.script().leftOut()).hasSize(10).startsWith("claim 1").endsWith("claim 10");
    }

    @Test
    void aLongTitleAndLongNamesAreCutToTheLengthThatIsStored() {
        ScriptCheck.Result result = check(s -> {
            s.put("title", "t".repeat(ScriptRules.MAX_TITLE + 1));
            ((ObjectNode) list(s, "characters").get(0)).put("name", "ế".repeat(ScriptRules.MAX_NAME + 1));
            ((ObjectNode) list(s, "places").get(0)).put("name", "p".repeat(ScriptRules.MAX_NAME + 1));
        });

        assertThat(result.broken()).isEmpty();
        assertThat(result.script().title()).isEqualTo("t".repeat(ScriptRules.MAX_TITLE));
        assertThat(result.script().characters().getFirst().name()).isEqualTo("ế".repeat(ScriptRules.MAX_NAME));
        assertThat(result.script().places().getFirst().name()).isEqualTo("p".repeat(ScriptRules.MAX_NAME));
    }

    private static final String MIDNIGHT = "Nửa đêm, nước sông dâng cao.";
    private static final String CAST_RULE = "its cast names at least one";
    private static final String PLACE_RULE = "never the first or the last scene";

    private static void cards(ObjectNode script, int... places) {
        for (int place : places) {
            ScriptAnswers.card(script, place, 3, MIDNIGHT);
        }
    }

    private static void cast(ObjectNode scene, String who) {
        ((ArrayNode) scene.path("cast")).removeAll().add(who);
    }

    private static void says(ObjectNode scene, String speaker) {
        ((ArrayNode) scene.path("lines")).addObject().put("speaker", speaker).put("text", "Nước lên rồi.");
    }

    static Stream<Arguments> acceptedMixes() {
        return Stream.of(
                mutation("cast scenes only", s -> { }),
                mutation("a cast scene of 4 seconds", s -> scene(s, 0).put("seconds", 4)),
                mutation("a card in the middle", s -> cards(s, 2)),
                mutation("two cards apart", s -> cards(s, 1, 3)),
                mutation("three cards", s -> cards(s, 1, 3, 5)),
                mutation("60 characters", s -> ScriptAnswers.card(s, 2, 8, "ế".repeat(60))),
                mutation("60 letters with separate accents", s -> ScriptAnswers.card(s, 2, 3,
                        Normalizer.normalize("ế".repeat(60), Normalizer.Form.NFD))));
    }

    static Stream<Arguments> refusedMixes() {
        return Stream.of(
                refused("four cards", s -> {
                    extraScenes(s, 5);
                    cards(s, 1, 3, 5, 7);
                }, "at most 3 cards"),
                refused("a card first", s -> cards(s, 0), PLACE_RULE),
                refused("a card last", s -> cards(s, 4), PLACE_RULE),
                refused("only a card", s -> {
                    list(s, "scenes").removeAll();
                    cards(s, 0);
                }, "4 to 21 scenes", "1 to 40 lines", PLACE_RULE),
                refused("two cards side by side", s -> cards(s, 2, 3), PLACE_RULE),
                refused("a cast scene of 3 seconds", s -> scene(s, 0).put("seconds", 3), "4 to 8"),
                refused("a cast scene without a cast", s -> scene(s, 0).putArray("cast"), CAST_RULE),
                refused("a cast of spaces", s -> cast(scene(s, 0), "  "), CAST_RULE),
                refused("a card with a character", s -> cast(ScriptAnswers.card(s, 2, 3, MIDNIGHT), "girl"),
                        "a card names no character"),
                // Both are cast scenes, because models fill an optional field with nothing.
                refused("a card without a text", s -> ScriptAnswers.card(s, 2, 4, ""), CAST_RULE, "motion"),
                refused("a card of spaces", s -> ScriptAnswers.card(s, 2, 4, " \n\u00a0 "), CAST_RULE, "motion"),
                refused("61 characters", s -> ScriptAnswers.card(s, 2, 3, "ế".repeat(61)), "1 to 60"),
                refused("a card with a line break", s -> ScriptAnswers.card(s, 2, 3, "Nửa đêm\nnước dâng"),
                        "line break"),
                refused("a card of 2 seconds", s -> ScriptAnswers.card(s, 2, 2, MIDNIGHT), "3 to 8"),
                refused("a card of 9 seconds", s -> ScriptAnswers.card(s, 2, 9, MIDNIGHT), "3 to 8"));
    }

    private static Arguments refused(String name, Consumer<ObjectNode> change, String... rules) {
        return Arguments.of(Named.of(name, change), rules);
    }

    @ParameterizedTest
    @MethodSource("acceptedMixes")
    void castScenesAndUpToThreeCardsBetweenThemAreAccepted(Consumer<ObjectNode> change) {
        assertThat(check(change).broken()).isEmpty();
    }

    /** The rules are named too: before there were cards most of these were refused for having no cast. */
    @ParameterizedTest
    @MethodSource("refusedMixes")
    void aMixThatBreaksARuleOfCardsIsRefusedForThatRuleAlone(Consumer<ObjectNode> change, String[] rules) {
        ScriptCheck.Result result = check(change);

        assertThat(result.script()).isNull();
        assertThat(result.broken()).hasSameSizeAs(rules);
        for (int i = 0; i < rules.length; i++) {
            assertThat(result.broken().get(i)).contains(rules[i]);
        }
    }

    @Test
    void onlyTheNarratorSpeaksOverACardAndThenItLastsFourSeconds() {
        assertThat(check(s -> says(ScriptAnswers.card(s, 2, 4, MIDNIGHT), "narrator")).broken()).isEmpty();

        assertThat(check(s -> says(ScriptAnswers.card(s, 2, 3, MIDNIGHT), "narrator")).broken())
                .singleElement().asString().contains("with a line 4 to 8");
        assertThat(check(s -> says(ScriptAnswers.card(s, 2, 4, MIDNIGHT), "girl")).broken())
                .singleElement().asString().contains("only narrator speaks over a card");
    }

    @Test
    void aCardIsKeptWithTheTextTheFilmWillShow() {
        Script.Scene card = check(s -> ScriptAnswers.card(s, 2, 3, " {Nửa đêm} 🌅,  nước  dâng \\ ")).script()
                .scenes().get(2);

        assertThat(card.cardText()).isEqualTo("Nửa đêm , nước dâng");
        assertThat(card.cast()).isEmpty();
        assertThat(card.seconds()).isEqualTo(3);
    }

    @Test
    void aCardTheFilmCouldNotShowIsRefusedWithoutRepeatingItsText() {
        for (String text : new String[] {"🌅", "{}", "Sông ‖ núi"}) {
            assertThat(check(s -> ScriptAnswers.card(s, 2, 3, text)).broken())
                    .singleElement().asString().startsWith("Scene 3: its cardText").doesNotContain(text);
        }
    }

    @Test
    void aWordForNothingInACastSceneIsAnsweredWithTheFieldToLeaveOut() {
        assertThat(check(s -> scene(s, 1).put("cardText", "none")).broken())
                .anyMatch(rule -> rule.contains("a scene that is no card has no cardText"));
    }

    @Test
    void aFilledInButEmptyCardTextLeavesACastSceneAsItWas() {
        ScriptCheck.Result without = check(s -> { });
        assertThat(without.script().scenes()).extracting(Script.Scene::cardText).containsOnlyNulls();

        assertThat(check(s -> list(s, "scenes").forEach(n -> ((ObjectNode) n).put("cardText", " "))))
                .isEqualTo(without);
        assertThat(check(s -> list(s, "scenes").forEach(n -> ((ObjectNode) n).putNull("cardText"))))
                .isEqualTo(without);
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
