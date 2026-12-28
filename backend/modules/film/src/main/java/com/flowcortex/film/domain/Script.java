package com.flowcortex.film.domain;

import java.util.List;

/**
 * An accepted script, cleaned. References are the script's own ids; a line is spoken by a character's id or by
 * {@link ScriptRules#NARRATOR}. {@code narratorVoice} and {@link Role#voice} are the writer's proposals and may be
 * {@code null}. {@code mood} is one of {@link ScriptRules#MOODS}.
 */
public record Script(String title, List<Role> characters, List<Role> places, String narratorVoice, List<Scene> scenes,
        List<String> leftOut, String mood) {

    /** A character or a place; {@code look} describes it for the picture model. */
    public record Role(String key, String name, String look, String voice) {
    }

    public record Scene(String place, int seconds, String time, String summary, List<String> cast, String picture,
            String motion, List<Line> lines) {
    }

    public record Line(String speaker, String text, String manner) {
    }
}
