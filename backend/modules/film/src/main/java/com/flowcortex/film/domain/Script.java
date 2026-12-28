package com.flowcortex.film.domain;

import java.util.List;
import java.util.Objects;

/**
 * An accepted script, cleaned. References are the script's own ids; a line is spoken by a character's id or by
 * {@link ScriptRules#NARRATOR}. {@code narratorVoice} and {@link Role#voice} are the writer's proposals and may be
 * {@code null}. {@code mood} is one of {@link ScriptRules#MOODS}.
 */
public record Script(String title, List<Role> characters, List<Role> places, String narratorVoice, List<Scene> scenes,
        List<String> leftOut, String mood) {

    /**
     * A character or a place; {@code look} describes it for the picture model and {@code reference} is the number of
     * the member's picture it is drawn from, or {@code null}.
     */
    public record Role(String key, String name, String look, String voice, Integer reference) {

        public Role(String key, String name, String look, String voice) {
            this(key, name, look, voice, null);
        }
    }

    /** This script with the pictures {@code draft} chose, by the ids of the roles; its own choices are dropped. */
    public Script withReferencesOf(Script draft) {
        return new Script(title, chosen(characters, draft.characters), chosen(places, draft.places), narratorVoice,
                scenes, leftOut, mood);
    }

    private static List<Role> chosen(List<Role> roles, List<Role> draft) {
        return roles.stream()
                .map(role -> new Role(role.key(), role.name(), role.look(), role.voice(), draft.stream()
                        .filter(drafted -> drafted.key().equals(role.key()))
                        .map(Role::reference)
                        .filter(Objects::nonNull)
                        .findFirst().orElse(null)))
                .toList();
    }

    /** {@code cardText} is the text of a card, a scene without a cast, and {@code null} for every other scene. */
    public record Scene(String place, int seconds, String time, String summary, List<String> cast, String picture,
            String motion, List<Line> lines, String cardText) {
    }

    public record Line(String speaker, String text, String manner) {
    }
}
