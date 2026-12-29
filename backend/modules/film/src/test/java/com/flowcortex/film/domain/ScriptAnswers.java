package com.flowcortex.film.domain;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Recorded answers of a script model, built so that a test can break one rule of an accepted one. */
public final class ScriptAnswers {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private ScriptAnswers() {
    }

    /** A girl, her grandmother and a narrator in four scenes at two places. */
    public static ObjectNode accepted() {
        ObjectNode script = JSON.createObjectNode();
        script.put("title", "Chiếc đèn lồng của bà");
        ArrayNode characters = script.putArray("characters");
        role(characters, "girl", "Bé Na", "A six year old girl in a yellow dress");
        role(characters, "gran", "Bà", "An old woman with grey hair in a brown blouse");
        ArrayNode places = script.putArray("places");
        role(places, "house", "Hiên nhà", "A wooden porch with a bamboo chair");
        role(places, "yard", "Sân", "A brick yard under a starfruit tree");
        script.put("narratorVoice", "v3");
        ArrayNode scenes = script.putArray("scenes");
        scene(scenes, "house", 6, "girl", "narrator", "Tối đó bé Na ngồi chờ bà.");
        scene(scenes, "house", 5, "gran", "gran", "Bà làm đèn cho con đây.");
        scene(scenes, "yard", 4, "girl", "girl", "Đèn đẹp quá bà ơi!");
        scene(scenes, "yard", 8, "gran", "narrator", "Hai bà cháu rước đèn quanh sân.");
        script.putArray("leftOut");
        return script;
    }

    public static List<Voice> voices() {
        return List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "an old woman", "female"),
                new Voice("v3", "a man", "male"));
    }

    static void role(ArrayNode list, String id, String name, String look) {
        list.addObject().put("id", id).put("name", name).put("look", look);
    }

    /** One scene with one line. */
    public static ObjectNode scene(ArrayNode scenes, String place, int seconds, String cast, String speaker,
            String words) {
        ObjectNode scene = scenes.addObject().put("place", place).put("seconds", seconds).put("time", "night")
                .put("summary", "Summary of the scene").put("picture", "A frame of the scene")
                .put("motion", "The camera moves slowly closer");
        scene.putArray("cast").add(cast);
        scene.putArray("lines").addObject().put("speaker", speaker).put("text", words).put("manner", "warm");
        return scene;
    }

    /** A card without a line, put in as the scene at {@code index}. */
    public static ObjectNode card(ObjectNode script, int index, int seconds, String cardText) {
        ObjectNode card = ((ArrayNode) script.path("scenes")).insertObject(index).put("place", "yard")
                .put("seconds", seconds).put("time", "night").put("summary", "The river rises")
                .put("picture", "A dark river without people").put("motion", "").put("cardText", cardText);
        card.putArray("cast");
        card.putArray("lines");
        return card;
    }
}
