package com.flowcortex.film.domain;

import java.util.List;

/** What a picture or clip model is told for one item. None of the rules of the script writer belongs here. */
public final class FilmPrompts {

    private static final String NO_TEXT = " No text, letters, numbers, signs or watermarks anywhere.";

    private static final String SHOWS_CHARACTER = " The reference picture shows this character: keep the face, hair, "
            + "build and clothes, drawn in the style named first. A change asked for goes before the picture.";
    private static final String SHOWS_PLACE = " The reference picture shows this place: keep its buildings, furniture "
            + "and colours, drawn in the style named first and without anybody who is in the picture. A change asked "
            + "for goes before the picture.";

    private FilmPrompts() {
    }

    /** {@code note} is the look the member asked for, or {@code null}; the rules come after it. */
    public static String characterSheet(FilmStyle style, Film.Cast character, String note) {
        return style.drawing() + ". Character reference sheet of one single character on a plain light background: on "
                + "the left the whole figure from head to feet, standing and facing forward; on the right a large view "
                + "of the face. " + character.look()
                + (character.referenceId() == null ? "" : SHOWS_CHARACTER)
                + asked("Change asked for this picture", note) + NO_TEXT;
    }

    public static String place(FilmStyle style, Film.Place place, String note) {
        return style.drawing() + ". A wide view of an empty setting. No people and no animals. " + place.look()
                + (place.referenceId() == null ? "" : SHOWS_PLACE)
                + asked("Change asked for this picture", note) + NO_TEXT;
    }

    /** The look asked for a character or place a picture shows. */
    public record Look(String name, String note) {
    }

    /**
     * The opening picture of a scene. Its reference pictures are the sheets of the scene's characters, in the order
     * of {@link Film.Scene#characterIds}, then the picture of its place. {@code note} is the change the member asked
     * of this picture and {@code all} the one asked of all scenes, each or {@code null}; {@code looks} are those of
     * the sources in use. The rules come after all of them. A card shows its place alone; its text is laid over the
     * picture later and is not told here.
     */
    public static String scene(FilmStyle style, Film.Scene scene, List<Film.Cast> characters, String note,
            String all, List<Look> looks) {
        StringBuilder asked = new StringBuilder(asked("Change asked for this picture", note))
                .append(asked("Change asked for every picture", all));
        looks.forEach(look -> asked.append(asked(look.name() + " now", look.note())));
        String frame = style.drawing() + ". One frame of a film, " + scene.timeOfDay() + " light. " + scene.picture()
                + asked;
        if (scene.card()) {
            return frame + " The reference picture shows the place. Draw that place empty. No people and no animals. "
                    + "Keep the middle of the picture calm, without small details." + NO_TEXT;
        }
        String names = String.join(", ", scene.characterIds().stream()
                .flatMap(id -> characters.stream().filter(character -> character.id().equals(id)))
                .map(Film.Cast::name)
                .toList());
        return frame + " The reference pictures show, in this order, the character sheets of " + names
                + " and last the place. Draw these characters only, each once and exactly as on its sheet, in that "
                + "place." + NO_TEXT;
    }

    /**
     * A change tried on the picture of a shot scene. Its first reference picture is that picture; the others, in the
     * order of {@code shown}, are the sheets and places it was not drawn from, each with its look or {@code null}.
     * The rules come after what the member asked.
     */
    public static String preview(FilmStyle style, String change, List<Look> shown) {
        StringBuilder asked = new StringBuilder(asked("Change asked for this picture", change));
        shown.forEach(look -> asked.append(asked(look.name() + " now", look.note())));
        return style.drawing() + ". The first reference picture is one frame of a film. Draw this same frame again "
                + "with one change." + (shown.isEmpty() ? "" : " The other reference pictures show, in this order, "
                + "how these look from now on: " + String.join(", ", shown.stream().map(Look::name).toList())
                + ". Draw them so.")
                + asked + " Change nothing else: keep the other characters, faces, clothes and things, the place, the "
                + "light, the camera and the composition of the first reference picture." + NO_TEXT;
    }

    /** A member's text, marked off as such. */
    private static String asked(String what, String text) {
        return text == null ? "" : " " + what + ": <<<" + unmarked(text) + ">>>.";
    }

    /**
     * A text as it goes between the markers of a prompt: it cannot hold one, so it cannot end its own part. A space
     * stands where the marker was, so that the characters around it do not make a new one.
     */
    public static String unmarked(String text) {
        return text.replaceAll("<{3,}|>{3,}", " ");
    }

    /** {@code direction} is what the member asked of this clip, or {@code null}; the rules come after it. */
    public static String clip(Film.Scene scene, String direction) {
        return "One continuous shot that starts from the given picture and keeps its characters, place and style. "
                + scene.motion() + asked("Direction asked for this shot", direction)
                + " No cut, no new person, no change of place." + NO_TEXT;
    }
}
