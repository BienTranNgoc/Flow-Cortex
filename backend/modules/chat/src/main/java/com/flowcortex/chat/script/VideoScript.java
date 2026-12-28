package com.flowcortex.chat.script;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.ScriptCard;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** A script the writer returned that passed every check. */
public record VideoScript(String title, String audio, boolean audioStated, int requestedScenes,
        List<String> unsupported, List<Scene> scenes, List<Assumption> assumptions) {

    /** {@code photo} is the number of one of the given photos, from 1; 0 when the AI draws the picture. */
    public record Scene(String narration, int photo, String picture) {
    }

    /** {@code scene} is an index into {@code scenes}. */
    public record Assumption(int scene, String text, String quote) {
    }

    /**
     * The card of this script. {@code current} is the card it is a new version of, or null; a title or voice the
     * member had set and the script kept stays the member's.
     */
    public ScriptCard toCard(List<Attachment> photos, ScriptCard current) {
        List<ScriptCard.Scene> cardScenes = new ArrayList<>();
        for (Scene scene : scenes) {
            boolean own = scene.photo() > 0;
            cardScenes.add(new ScriptCard.Scene(UUID.randomUUID().toString(), scene.narration(),
                    own ? ScriptCard.SOURCE_PHOTO : ScriptCard.SOURCE_AI,
                    own ? photos.get(scene.photo() - 1).uploadId() : null, scene.picture()));
        }
        List<ScriptCard.Assumption> assumed = new ArrayList<>(assumptions.stream().map(assumption ->
                new ScriptCard.Assumption(cardScenes.get(assumption.scene()).id(), assumption.text(),
                        assumption.quote())).toList());
        if (current != null) {
            carryOver(current, cardScenes, assumed);
        }
        List<ScriptCard.Note> notes = new ArrayList<>();
        if (requestedScenes > ScriptCard.MAX_SCENES) {
            notes.add(new ScriptCard.Note("max_scenes", requestedScenes));
        }
        unsupported.forEach(item -> notes.add(new ScriptCard.Note(item.toLowerCase(Locale.ROOT), null)));
        boolean titleByAssistant = current == null || current.titleByAssistant() || !title.equals(current.title());
        boolean audioByAssistant = !audioStated
                && (current == null || current.audioByAssistant() || !audio.equals(current.audio()));
        return new ScriptCard(ScriptCard.TYPE, "pending", current == null ? 1 : current.version() + 1, 0, title,
                titleByAssistant, audio, audioByAssistant, photos, cardScenes, assumed, notes);
    }

    /**
     * Adds what the current card warns of and this script still says, whether or not the model listed it again.
     * Numbers are left out: they were checked anew against the member's messages.
     */
    private static void carryOver(ScriptCard current, List<ScriptCard.Scene> scenes,
            List<ScriptCard.Assumption> assumed) {
        for (ScriptCard.Assumption old : ScriptCard.stillSaid(current.assumptions(), current.scenes())) {
            if (ScriptAnswer.NEEDS_CHECK.equals(old.text())
                    || assumed.stream().anyMatch(entry -> entry.quote().equals(old.quote()))) {
                continue;
            }
            scenes.stream().filter(scene -> scene.narration().contains(old.quote())).findFirst().ifPresent(scene ->
                    assumed.add(new ScriptCard.Assumption(scene.id(), old.text(), old.quote())));
        }
    }
}
