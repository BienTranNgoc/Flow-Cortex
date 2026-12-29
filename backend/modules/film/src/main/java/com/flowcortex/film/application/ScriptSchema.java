package com.flowcortex.film.application;

import com.flowcortex.film.domain.ScriptRules;
import java.util.Arrays;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The shape asked of both script models. What the shape cannot say is judged by the answer check. */
final class ScriptSchema {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final String SCHEMA = build(false);
    /** For a writer that is given pictures: each character and place may name the one it is drawn from. */
    static final String WITH_PICTURES = build(true);

    private ScriptSchema() {
    }

    private static String build(boolean pictures) {
        ObjectNode character = object("id", "name", "look");
        put(character, "id", string());
        put(character, "name", string());
        put(character, "look", string());
        put(character, "voice", string());
        ObjectNode place = object("id", "name", "look");
        put(place, "id", string());
        put(place, "name", string());
        put(place, "look", string());
        if (pictures) {
            put(character, "reference", JSON.createObjectNode().put("type", "INTEGER"));
            put(place, "reference", JSON.createObjectNode().put("type", "INTEGER"));
        }

        ObjectNode line = object("speaker", "text");
        put(line, "speaker", string());
        put(line, "text", string());
        put(line, "manner", string());

        ObjectNode scene = object("place", "seconds", "time", "summary", "cast", "picture", "motion", "lines");
        put(scene, "place", string());
        put(scene, "seconds", JSON.createObjectNode().put("type", "INTEGER")
                .put("minimum", ScriptRules.MIN_CARD_SECONDS).put("maximum", ScriptRules.MAX_SCENE_SECONDS));
        ObjectNode time = string();
        ArrayNode times = time.putArray("enum");
        ScriptRules.TIMES.forEach(times::add);
        put(scene, "time", time);
        put(scene, "summary", string());
        put(scene, "cardText", string());
        // None in a card.
        put(scene, "cast", array(string(), 0, ScriptRules.MAX_CHARACTERS));
        put(scene, "picture", string());
        put(scene, "motion", string());
        put(scene, "lines", array(line, 0, ScriptRules.MAX_LINES));

        ObjectNode script = object("title", "characters", "places", "scenes", "leftOut", "mood");
        put(script, "title", string());
        ObjectNode mood = string();
        ArrayNode moods = mood.putArray("enum");
        ScriptRules.MOODS.forEach(moods::add);
        put(script, "mood", mood);
        put(script, "characters", array(character, 1, ScriptRules.MAX_CHARACTERS));
        put(script, "places", array(place, 1, ScriptRules.MAX_PLACES));
        put(script, "narratorVoice", string());
        put(script, "scenes", array(scene, ScriptRules.MIN_SCENES, ScriptRules.MAX_SCENES));
        put(script, "leftOut", array(string(), 0, ScriptRules.MAX_LEFT_OUT));
        return script.toString();
    }

    private static ObjectNode object(String... required) {
        ObjectNode node = JSON.createObjectNode().put("type", "OBJECT");
        node.putObject("properties");
        ArrayNode list = node.putArray("required");
        Arrays.asList(required).forEach(list::add);
        return node;
    }

    private static void put(ObjectNode object, String name, ObjectNode type) {
        ((ObjectNode) object.get("properties")).set(name, type);
    }

    private static ObjectNode string() {
        return JSON.createObjectNode().put("type", "STRING");
    }

    private static ObjectNode array(ObjectNode items, int least, int most) {
        ObjectNode node = JSON.createObjectNode().put("type", "ARRAY").put("minItems", least).put("maxItems", most);
        node.set("items", items);
        return node;
    }
}
