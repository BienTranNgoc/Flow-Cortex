package com.flowcortex.film.domain;

import static com.flowcortex.film.domain.ScriptRules.MAX_CARDS;
import static com.flowcortex.film.domain.ScriptRules.MAX_CHARACTERS;
import static com.flowcortex.film.domain.ScriptRules.MAX_DESCRIPTION;
import static com.flowcortex.film.domain.ScriptRules.MAX_KEY;
import static com.flowcortex.film.domain.ScriptRules.MAX_LEFT_OUT;
import static com.flowcortex.film.domain.ScriptRules.MAX_LINE;
import static com.flowcortex.film.domain.ScriptRules.MAX_LINES;
import static com.flowcortex.film.domain.ScriptRules.MAX_MANNER;
import static com.flowcortex.film.domain.ScriptRules.MAX_NAME;
import static com.flowcortex.film.domain.ScriptRules.MAX_PLACES;
import static com.flowcortex.film.domain.ScriptRules.MAX_SCENES;
import static com.flowcortex.film.domain.ScriptRules.MAX_SCENE_SECONDS;
import static com.flowcortex.film.domain.ScriptRules.MAX_SUMMARY;
import static com.flowcortex.film.domain.ScriptRules.MAX_TITLE;
import static com.flowcortex.film.domain.ScriptRules.MIN_CARD_SECONDS;
import static com.flowcortex.film.domain.ScriptRules.MIN_SCENES;
import static com.flowcortex.film.domain.ScriptRules.MIN_SCENE_SECONDS;
import static com.flowcortex.film.domain.ScriptRules.NARRATOR;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Judges an answer of a script model against {@link ScriptRules}. Every broken rule is named in words the model can
 * act on; nothing of the story is repeated in them, so they may be logged.
 */
public final class ScriptCheck {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern FENCE = Pattern.compile("\\A\\s*```[a-zA-Z]*\\s*(.*?)\\s*```\\s*\\z", Pattern.DOTALL);
    private static final Pattern STAGE_DIRECTION = Pattern.compile("\\[[^\\]]*]|[\\[\\]]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern UNSTORABLE = Pattern.compile("[\\p{Cc}\\p{Cs}&&[^\\s]]");

    /** {@code script} is {@code null} exactly when {@code broken} is not empty. */
    public record Result(Script script, List<String> broken) {
    }

    /**
     * The saved characters every script has to show: {@code pictures} are the numbers of their pictures, for a writer
     * that chooses references, and {@code names} their names by their ids in the script to review.
     */
    public record Saved(Set<Integer> pictures, Map<String, String> names) {

        public static final Saved NONE = new Saved(Set.of(), Map.of());
    }

    private final List<String> broken = new ArrayList<>();
    private final int pictures;
    private final Saved saved;

    private ScriptCheck(int pictures, Saved saved) {
        this.pictures = pictures;
        this.saved = saved;
    }

    public static Result check(String answer) {
        return check(answer, 0);
    }

    /** {@code pictures} is how many the member gave: a role that names another number is drawn from words. */
    public static Result check(String answer, int pictures) {
        return check(answer, pictures, Saved.NONE);
    }

    /** As {@link #check(String, int)}; a script without one of the {@code saved} characters breaks a rule. */
    public static Result check(String answer, int pictures, Saved saved) {
        ScriptCheck check = new ScriptCheck(pictures, saved);
        Script script = check.read(answer);
        return new Result(check.broken.isEmpty() ? script : null, List.copyOf(check.broken));
    }

    private Script read(String answer) {
        JsonNode root;
        try {
            root = JSON.readTree(FENCE.matcher(answer).replaceFirst("$1"));
        } catch (JacksonException e) {
            root = null;
        }
        if (root == null || !root.isObject()) {
            broken.add("The answer must be one JSON object.");
            return null;
        }
        String title = cut(text(root, "title"), MAX_TITLE);
        require(!title.isEmpty(), "The script needs a title.");
        List<Script.Role> characters = roles(root.path("characters"), "character", MAX_CHARACTERS);
        List<Script.Role> places = roles(root.path("places"), "place", MAX_PLACES);
        Set<String> characterKeys = keys(characters);
        Set<String> placeKeys = keys(places);
        List<Script.Scene> scenes = new ArrayList<>();
        for (JsonNode scene : root.path("scenes")) {
            scenes.add(scene(scene, scenes.size() + 1, characterKeys, placeKeys));
        }
        require(scenes.size() >= MIN_SCENES && scenes.size() <= MAX_SCENES,
                "A script has " + MIN_SCENES + " to " + MAX_SCENES + " scenes, not " + scenes.size() + ".");
        int lines = scenes.stream().mapToInt(scene -> scene.lines().size()).sum();
        require(lines >= 1 && lines <= MAX_LINES, "A script has 1 to " + MAX_LINES + " lines, not " + lines + ".");
        requireCardsApart(scenes);
        requireSaved(characters, places, scenes);
        List<String> leftOut = new ArrayList<>();
        for (JsonNode entry : root.path("leftOut")) {
            String said = entry.isString() ? cut(clean(entry.asString()), MAX_LINE) : "";
            if (!said.isEmpty() && leftOut.size() < MAX_LEFT_OUT) {
                leftOut.add(said);
            }
        }
        // Never a broken rule: a good script is not thrown away for its music.
        String mood = text(root, "mood");
        return new Script(title, characters, places, blankToNull(text(root, "narratorVoice")), List.copyOf(scenes),
                List.copyOf(leftOut), ScriptRules.MOODS.contains(mood) ? mood : ScriptRules.CALM);
    }

    private void requireCardsApart(List<Script.Scene> scenes) {
        int cards = 0;
        for (int i = 0; i < scenes.size(); i++) {
            if (scenes.get(i).cardText() != null) {
                cards++;
                require(i > 0 && i < scenes.size() - 1 && scenes.get(i - 1).cardText() == null, "Scene " + (i + 1)
                        + ": a card is never the first or the last scene and never comes right after another card.");
            }
        }
        require(cards <= MAX_CARDS, "A script has at most " + MAX_CARDS + " cards, not " + cards + ".");
    }

    /** Neither rule holds an id or a name: both may come from the member's words. */
    private void requireSaved(List<Script.Role> characters, List<Script.Role> places, List<Script.Scene> scenes) {
        Set<String> seen = new LinkedHashSet<>();
        scenes.forEach(scene -> seen.addAll(scene.cast()));
        for (Integer number : saved.pictures()) {
            List<Script.Role> drawn = Stream.concat(characters.stream(), places.stream())
                    .filter(role -> number.equals(role.reference())).toList();
            require(drawn.size() == 1 && characters.contains(drawn.getFirst())
                            && seen.contains(drawn.getFirst().key()),
                    "Picture " + number + " shows a saved character: exactly one character and no place has reference "
                            + number + ", and that character is in the cast of at least one scene.");
        }
        // The picture follows the id, so an id under another name would draw somebody else from it.
        require(saved.names().entrySet().stream().allMatch(kept -> seen.contains(kept.getKey())
                        && characters.stream().anyMatch(character -> character.key().equals(kept.getKey())
                                && character.name().equalsIgnoreCase(kept.getValue()))),
                "Every kept character keeps its id and its name and is in the cast of at least one scene.");
    }

    private List<Script.Role> roles(JsonNode list, String what, int most) {
        List<Script.Role> roles = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode entry : list) {
            String key = text(entry, "id");
            String name = cut(text(entry, "name"), MAX_NAME);
            String look = cut(text(entry, "look"), MAX_DESCRIPTION);
            String label = what + " " + (roles.size() + 1);
            require(!key.isEmpty() && key.length() <= MAX_KEY && seen.add(key),
                    "The " + label + " needs a short id of its own.");
            require(!name.isEmpty() && !look.isEmpty(), "The " + label + " needs a name and a look.");
            require(!NARRATOR.equalsIgnoreCase(key) && !NARRATOR.equalsIgnoreCase(name),
                    "The narrator is never a " + what + ".");
            // Never a broken rule: a good script is not thrown away for a picture nobody gave.
            JsonNode reference = entry.path("reference");
            boolean given = reference.isIntegralNumber() && reference.canConvertToInt()
                    && reference.intValue() >= 1 && reference.intValue() <= pictures;
            roles.add(new Script.Role(key, name, look, blankToNull(text(entry, "voice")),
                    given ? reference.intValue() : null));
        }
        require(!roles.isEmpty() && roles.size() <= most,
                "A script has 1 to " + most + " " + what + "s, not " + roles.size() + ".");
        return List.copyOf(roles);
    }

    private Script.Scene scene(JsonNode scene, int number, Set<String> characters, Set<String> places) {
        String label = "Scene " + number + ": ";
        String place = text(scene, "place");
        require(places.contains(place), label + "its place must be the id of one of the places.");
        String cardText = cardText(scene, label);
        boolean card = cardText != null;
        JsonNode length = scene.path("seconds");
        int seconds = length.isIntegralNumber() && length.canConvertToInt() ? length.intValue() : 0;
        int least = card && scene.path("lines").isEmpty() ? MIN_CARD_SECONDS : MIN_SCENE_SECONDS;
        String usual = MIN_SCENE_SECONDS + " to " + MAX_SCENE_SECONDS + ".";
        require(seconds >= least && seconds <= MAX_SCENE_SECONDS, label + (card
                ? "a card lasts a whole number of seconds, " + MIN_CARD_SECONDS + " to " + MAX_SCENE_SECONDS
                        + ", and with a line " + usual
                : "it lasts a whole number of seconds, " + usual));
        String time = text(scene, "time");
        require(ScriptRules.TIMES.contains(time),
                label + "its time is one of " + String.join(", ", ScriptRules.TIMES) + ".");
        String summary = text(scene, "summary");
        require(!summary.isEmpty() && length(summary) <= MAX_SUMMARY,
                label + "its summary has 1 to " + MAX_SUMMARY + " characters.");
        Set<String> cast = new LinkedHashSet<>();
        for (JsonNode member : scene.path("cast")) {
            if (member.isString() && characters.contains(clean(member.asString()))) {
                cast.add(clean(member.asString()));
            }
        }
        if (card) {
            require(cast.isEmpty(), label + "a card names no character in its cast; a scene that is no card has no "
                    + "cardText.");
        } else {
            require(!cast.isEmpty(), label + "its cast names at least one of the characters, unless it is a card "
                    + "with a cardText.");
        }
        String picture = cut(text(scene, "picture"), MAX_DESCRIPTION);
        String motion = cut(text(scene, "motion"), MAX_DESCRIPTION);
        require(!picture.isEmpty() && (card || !motion.isEmpty()),
                label + (card ? "it needs a picture description." : "it needs a picture and a motion description."));
        List<Script.Line> lines = new ArrayList<>();
        for (JsonNode line : scene.path("lines")) {
            lines.add(line(line, label, characters));
        }
        require(!card || lines.stream().allMatch(line -> NARRATOR.equals(line.speaker())),
                label + "only " + NARRATOR + " speaks over a card.");
        return new Script.Scene(place, seconds, time, summary, List.copyOf(cast), picture, motion,
                List.copyOf(lines), cardText);
    }

    /** The text of a card, or {@code null} for a cast scene: models also fill in an optional field with nothing. */
    private String cardText(JsonNode scene, String label) {
        if (text(scene, "cardText").isEmpty()) {
            return null;
        }
        // From the answer itself: a cleaned text shows no line break any more.
        CardText card = CardText.of(scene.path("cardText").asString());
        card.broken().forEach(rule -> require(false, label + rule.told()));
        return card.text();
    }

    private Script.Line line(JsonNode line, String label, Set<String> characters) {
        String speaker = text(line, "speaker");
        String words = spoken(text(line, "text"));
        String manner = spoken(text(line, "manner"));
        require(NARRATOR.equals(speaker) || characters.contains(speaker),
                label + "a line is spoken by a character's id or by " + NARRATOR + ".");
        require(!words.isEmpty() && length(words) <= MAX_LINE,
                label + "a line has 1 to " + MAX_LINE + " characters of spoken words.");
        require(length(manner) <= MAX_MANNER,
                label + "a manner of speech has at most " + MAX_MANNER + " characters.");
        return new Script.Line(speaker, words, manner);
    }

    private void require(boolean holds, String rule) {
        if (!holds && !broken.contains(rule)) {
            broken.add(rule);
        }
    }

    private static Set<String> keys(List<Script.Role> roles) {
        Set<String> keys = new LinkedHashSet<>();
        roles.forEach(role -> keys.add(role.key()));
        return keys;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? clean(value.asString()) : "";
    }

    /**
     * What a member wrote, as a line of the script is kept: square brackets with their content out, then as
     * {@link #clean}, cut at {@code most} characters.
     */
    public static String typed(String text, int most) {
        return cut(spoken(text), most);
    }

    private static String spoken(String text) {
        return clean(STAGE_DIRECTION.matcher(text).replaceAll(" "));
    }

    /** Composed accents, one line, single spaces, and nothing a database text cannot hold. */
    private static String clean(String text) {
        String stored = UNSTORABLE.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll("");
        return SPACES.matcher(stored).replaceAll(" ").strip();
    }

    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    /** At most the first {@code most} characters, each of them whole. */
    public static String cut(String text, int most) {
        return length(text) <= most ? text : text.substring(0, text.offsetByCodePoints(0, most)).strip();
    }

    private static String blankToNull(String text) {
        return text.isEmpty() ? null : text;
    }
}
