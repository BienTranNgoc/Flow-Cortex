package com.flowcortex.chat.cards;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The payload of a video script card, as stored and as the member's thread reads it. */
public record ScriptCard(String type, String state, int version, int revision, String title,
        boolean titleByAssistant, String audio, boolean audioByAssistant, List<Attachment> photos,
        List<Scene> scenes, List<Assumption> assumptions, List<Note> notes) {

    public static final String TYPE = "video_script";

    public static final int MAX_SCENES = 6;
    public static final int MAX_PHOTOS = 10;
    public static final int MAX_TITLE_CHARS = 120;
    /** What a saved draft may hold in one narration or picture description. */
    public static final int MAX_TEXT_CHARS = 2000;

    public static final String SOURCE_PHOTO = "photo";
    public static final String SOURCE_AI = "ai";
    public static final String VOICE_FEMALE = "VOICE_FEMALE";
    public static final String VOICE_MALE = "VOICE_MALE";
    public static final String SILENT = "NONE";

    /** A scene keeps both its photo and its picture description, so switching the source loses nothing. */
    public record Scene(String id, String narration, String source, UUID uploadId, String picture) {
    }

    /** Something the assistant made up; {@code quote} is the words of the scene's narration that say it. */
    public record Assumption(String sceneId, String text, String quote) {
    }

    public record Note(String code, Integer value) {
    }

    /** Assumptions whose scene is still there and still says the quoted words. */
    public static List<Assumption> stillSaid(List<Assumption> assumptions, List<Scene> scenes) {
        return assumptions.stream().filter(assumption -> scenes.stream().anyMatch(scene ->
                scene.id().equals(assumption.sceneId()) && scene.narration().contains(assumption.quote()))).toList();
    }

    /** The script card of a message payload; empty for any other payload. */
    public static Optional<ScriptCard> read(JsonMapper json, String payload) {
        if (payload == null) {
            return Optional.empty();
        }
        try {
            JsonNode node = json.readTree(payload);
            return TYPE.equals(node.path("type").asString("")) ? Optional.of(json.treeToValue(node, ScriptCard.class))
                    : Optional.empty();
        } catch (JacksonException e) {
            LoggerFactory.getLogger(ScriptCard.class).warn("chat.card outcome=unreadable_script", e);
            return Optional.empty();
        }
    }
}
