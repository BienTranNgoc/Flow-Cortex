package com.flowcortex.film.domain;

import java.util.List;

/** What a picture or clip model is told for one item. None of the rules of the script writer belongs here. */
public final class FilmPrompts {

    private static final String NO_TEXT = " No text, letters, numbers, signs or watermarks anywhere.";

    private FilmPrompts() {
    }

    public static String characterSheet(FilmStyle style, Film.Cast character) {
        return style.drawing() + ". Character reference sheet of one single character on a plain light background: on "
                + "the left the whole figure from head to feet, standing and facing forward; on the right a large view "
                + "of the face. " + character.look() + NO_TEXT;
    }

    public static String place(FilmStyle style, Film.Place place) {
        return style.drawing() + ". A wide view of an empty setting. No people and no animals. " + place.look()
                + NO_TEXT;
    }

    /**
     * The opening picture of a scene. Its reference pictures are the sheets of the scene's characters, in the order
     * of {@link Film.Scene#characterIds}, then the picture of its place. {@code note} is the change the member asked
     * for, or {@code null}; the rules come after it.
     */
    public static String scene(FilmStyle style, Film.Scene scene, List<Film.Cast> characters, String note) {
        String asked = note == null ? "" : " Change asked for this picture: <<<" + note + ">>>.";
        String names = String.join(", ", scene.characterIds().stream()
                .flatMap(id -> characters.stream().filter(character -> character.id().equals(id)))
                .map(Film.Cast::name)
                .toList());
        return style.drawing() + ". One frame of a film, " + scene.timeOfDay() + " light. " + scene.picture()
                + asked + " The reference pictures show, in this order, the character sheets of " + names
                + " and last the place. Draw these characters only, each once and exactly as on its sheet, in that "
                + "place." + NO_TEXT;
    }

    public static String clip(Film.Scene scene) {
        return "One continuous shot that starts from the given picture and keeps its characters, place and style. "
                + scene.motion() + " No cut, no new person, no change of place." + NO_TEXT;
    }
}
