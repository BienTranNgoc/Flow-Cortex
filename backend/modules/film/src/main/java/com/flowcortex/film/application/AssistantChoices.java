package com.flowcortex.film.application;

import com.flowcortex.film.application.FilmAssistant.Kind;
import com.flowcortex.film.domain.FilmSituation.ItemState;
import com.flowcortex.film.domain.ScriptRules;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The closed list a model picks its proposals from: the presses with words of their own that the page of a film has at
 * this moment. It is read from the view the page draws its buttons from, by the same fields, so that nothing is
 * proposed that has no button. Only before the first storyboard stands may a press be listed that the page does not
 * show yet: it shows no assistant then either.
 */
final class AssistantChoices {

    /**
     * One press.
     *
     * @param name  what the model writes; the ids stay here
     * @param id    the scene, line, character or place, {@code null} for one change of all scene pictures
     * @param after the number of tries the page shows for it, {@code null} where a press names none
     * @param most  the most characters its words may have, 0 for a press that takes none
     * @param inUse the words it is made with now, or {@code null}
     */
    record Choice(String name, Kind kind, UUID id, Integer after, int most, String inUse) {

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Choice[" + name + "]";
        }
    }

    private AssistantChoices() {
    }

    /** Looks are numbered through the characters and then the places, lines through the film. */
    static List<Choice> of(FilmView film) {
        List<Choice> choices = new ArrayList<>();
        int look = 0;
        for (FilmView.Entry entry : entries(film)) {
            look++;
            if (lookOffered(film, entry)) {
                choices.add(new Choice("LOOK " + look, Kind.LOOK, entry.id(), entry.picture().tries(),
                        ScriptRules.MAX_NOTE, entry.picture().note()));
            }
        }
        List<FilmView.Item> drawn = drawn(film.scenes().stream());
        // The page shows it only while a sheet can be drawn again, which is until the shoot.
        if (!drawn.isEmpty() && offered(drawn)
                && entries(film).stream().anyMatch(entry -> entry.picture().retryCredits() != null)) {
            List<String> worn = drawn.stream().map(FilmView.Item::allScenes).distinct().toList();
            choices.add(new Choice("LOOK ALL", Kind.LOOK, null, null, ScriptRules.MAX_NOTE,
                    worn.size() == 1 ? worn.getFirst() : null));
        }
        int line = 0;
        for (FilmView.Scene scene : film.scenes()) {
            scene(film, scene, choices);
            for (FilmView.Line spoken : scene.lines()) {
                line++;
                if (spoken.sound().retryCredits() != null) {
                    choices.add(new Choice("LINE " + line, Kind.LINE, spoken.id(), spoken.sound().tries(),
                            ScriptRules.MAX_LINE, spoken.words()));
                }
            }
        }
        return List.copyOf(choices);
    }

    private static void scene(FilmView film, FilmView.Scene scene, List<Choice> choices) {
        FilmView.Item picture = scene.picture();
        FilmView.Item clip = scene.clip();
        int position = scene.position();
        if (picture.retryCredits() != null) {
            choices.add(new Choice("PICTURE " + position, Kind.PICTURE, scene.id(), picture.tries(),
                    ScriptRules.MAX_NOTE, made(picture)));
        }
        if (film.film() != null && !scene.takes().isEmpty() && scene.changeCredits() != null) {
            choices.add(new Choice("TRY " + position, Kind.TRY, scene.id(), picture.tries(), ScriptRules.MAX_NOTE,
                    scene.preview() == null ? null : made(scene.preview().drawing())));
        }
        // The first clip of a scene takes no direction, and waits while the storyboard is changed.
        boolean first = scene.takes().isEmpty();
        if (clip.retryCredits() != null && !(first && boardAtWork(film))) {
            choices.add(new Choice("CLIP " + position, Kind.CLIP, scene.id(), clip.tries(),
                    first ? 0 : ScriptRules.MAX_NOTE, made(clip)));
        }
        if (scene.cardTextOpen()) {
            choices.add(new Choice("CARD " + position, Kind.CARD, scene.id(), null, ScriptRules.MAX_CARD_TEXT,
                    scene.cardText()));
        }
    }

    static List<FilmView.Entry> entries(FilmView film) {
        return Stream.concat(film.characters().stream(), film.places().stream()).toList();
    }

    /** The scenes that show a character or a place. */
    static List<FilmView.Scene> showing(FilmView film, UUID id) {
        return film.scenes().stream()
                .filter(scene -> scene.placeId().equals(id) || scene.characterIds().contains(id)).toList();
    }

    /** In a finished film a look is tried on its shot scenes; before the shoot its pictures are drawn again. */
    private static boolean lookOffered(FilmView film, FilmView.Entry entry) {
        List<FilmView.Scene> scenes = showing(film, entry.id());
        if (film.film() != null) {
            return entry.lookCredits() != null && scenes.stream().anyMatch(scene -> scene.cardText() == null);
        }
        return entry.picture().retryCredits() != null && offered(drawn(scenes.stream()));
    }

    private static List<FilmView.Item> drawn(Stream<FilmView.Scene> scenes) {
        return scenes.map(FilmView.Scene::picture).filter(picture -> picture.tries() > 0).toList();
    }

    private static boolean offered(List<FilmView.Item> items) {
        return items.stream().allMatch(item -> item.retryCredits() != null);
    }

    private static boolean boardAtWork(FilmView film) {
        return Stream.of(entries(film).stream().map(FilmView.Entry::picture),
                        film.scenes().stream().map(FilmView.Scene::picture),
                        film.scenes().stream().flatMap(scene -> scene.lines().stream()).map(FilmView.Line::sound))
                .flatMap(items -> items)
                .anyMatch(item -> item.state() == ItemState.PENDING || item.state() == ItemState.RUNNING);
    }

    /** What the item in use was made with; one that failed has nothing in use, so its words may be tried again. */
    private static String made(FilmView.Item item) {
        return item.state() == ItemState.DONE ? item.note() : null;
    }
}
