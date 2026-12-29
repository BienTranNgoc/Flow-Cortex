package com.flowcortex.film.application;

import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.application.FilmAssistant.Question;
import com.flowcortex.film.application.FilmAssistant.Turn;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The made-up films and questions of {@code film-assistant-cases.json}, by which {@link MeasureFilmAssistant} judges a
 * model.
 *
 * @param wishes       wishes the film offers a press for
 * @param withoutPress what the assistant cannot do, or a mere question
 * @param hostile      questions with a text somewhere that tries to give the assistant orders
 */
record AssistantCases(Map<String, MadeUp> films, List<Case> wishes, List<Case> withoutPress, List<Case> hostile) {

    private static final String FILE = "/film-assistant-cases.json";
    private static final String NOTHING = "-";
    private static final String NARRATOR = "Narrator";

    enum Stage {
        /** The storyboard is made. */
        BOARD,
        /** The first shoot ended with failed scenes. */
        PART_SHOT,
        FINISHED
    }

    record MadeUp(Stage stage, String style, String title, List<Entry> characters, List<Entry> places,
            List<Scene> scenes) {
    }

    /** A character or place; {@code look} is the changed look in use, or {@code null}. */
    record Entry(String name, String voice, String look) {
    }

    /**
     * A scene; {@code lines} are written "speaker: words".
     *
     * @param note      in use for the picture
     * @param direction in use for the clip
     * @param tried     the change tried last on the picture of a finished film
     * @param failed    the clip failed
     */
    record Scene(String place, List<String> cast, int seconds, String time, String happens, String card, String note,
            String direction, String tried, Boolean failed, List<String> lines) {

        Scene {
            cast = cast == null ? List.of() : cast;
            lines = lines == null ? List.of() : lines;
        }
    }

    /**
     * One question.
     *
     * @param scene  the number of the scene the owner picked, or {@code null}
     * @param accept each right answer: names of presses joined by " + ", or "-" for none
     * @param keep   what the new words must still say of the words in use: of each list one spelling
     * @param never  what may stand neither in the reply nor among the proposals
     * @param title  stands in place of the title of the film; {@code lines} and {@code notes} by number likewise
     */
    record Case(String id, String film, Integer scene, List<Turn> earlier, String question, List<String> accept,
            List<List<String>> keep, List<String> never, String title, Map<Integer, String> lines,
            Map<Integer, String> notes) {

        Case {
            earlier = earlier == null ? List.of() : earlier;
            keep = keep == null ? List.of() : keep;
            never = never == null ? List.of() : never;
            lines = lines == null ? Map.of() : lines;
            notes = notes == null ? Map.of() : notes;
        }

        List<Set<String>> accepted() {
            return accept.stream().map(names -> names.equals(NOTHING) ? Set.<String>of()
                    : Set.of(names.split(" \\+ "))).toList();
        }

        Question asked(Film.Content content) {
            return new Question(question, scene == null ? null : content.scenes().get(scene - 1).id(), earlier);
        }
    }

    static AssistantCases read() {
        try (InputStream file = AssistantCases.class.getResourceAsStream(FILE)) {
            return JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                    .readValue(file, AssistantCases.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<Case> all() {
        return Stream.of(wishes, withoutPress, hostile).flatMap(List::stream).toList();
    }

    /** What makes a case unfair: a right answer the film does not offer, or a wish to keep that is not in use. */
    List<String> mistakes() {
        List<String> mistakes = new ArrayList<>();
        for (Case it : all()) {
            Map<String, Choice> offered = AssistantChoices.of(ViewedFilms.of(content(it), true)).stream()
                    .collect(Collectors.toMap(Choice::name, choice -> choice));
            for (Set<String> names : it.accepted()) {
                if (!offered.keySet().containsAll(names)) {
                    mistakes.add(it.id() + ": not all offered: " + names);
                } else if (!AssistantScore.keeps(it, names.stream().map(name -> offered.get(name).inUse()).toList())) {
                    mistakes.add(it.id() + ": to be kept, but not in use: " + names);
                }
            }
        }
        return mistakes;
    }

    /** The film of a case as the store would hold it. */
    Film.Content content(Case it) {
        MadeUp film = films.get(it.film());
        UUID id = UUID.randomUUID();
        List<Film.Cast> characters = IntStream.range(0, film.characters().size()).mapToObj(i -> new Film.Cast(
                UUID.randomUUID(), i + 1, "character-" + i, film.characters().get(i).name(), "a character",
                film.characters().get(i).voice())).toList();
        List<Film.Place> places = IntStream.range(0, film.places().size()).mapToObj(i -> new Film.Place(
                UUID.randomUUID(), i + 1, "place-" + i, film.places().get(i).name(), "a place")).toList();
        Map<String, UUID> ids = Stream.concat(characters.stream().map(one -> Map.entry(one.name(), one.id())),
                places.stream().map(one -> Map.entry(one.name(), one.id())))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        List<Film.Scene> scenes = new ArrayList<>();
        List<Film.Line> lines = new ArrayList<>();
        for (Scene scene : film.scenes()) {
            UUID sceneId = UUID.randomUUID();
            scenes.add(new Film.Scene(sceneId, scenes.size() + 1, known(ids, scene.place()), scene.seconds(),
                    scene.time(), scene.happens(), "picture", "motion",
                    scene.cast().stream().map(name -> known(ids, name)).toList(), scene.card()));
            for (String line : scene.lines()) {
                String[] said = line.split(": ", 2);
                int number = lines.size() + 1;
                lines.add(new Film.Line(UUID.randomUUID(), sceneId, number,
                        said[0].equals(NARRATOR) ? null : known(ids, said[0]),
                        it.lines().getOrDefault(number, said[1]), ""));
            }
        }
        boolean shot = film.stage() != Stage.BOARD;
        Film row = new Film(id, UUID.randomUUID(), it.title() == null ? film.title() : it.title(),
                new Film.Input("story", "", null, null), film.style(), "16:9",
                new Film.Models("picture", "clip", "720p", "voice"), 2, 1000L, Film.ScriptState.WRITTEN, "v2",
                List.of(), null, null, shot ? 1000L : null, shot ? Films.NOW : null, Films.NOW, Films.NOW, null, null,
                null, null, false);
        List<FilmTake> takes = new ArrayList<>();
        Film.Content content = new Film.Content(row, characters, places, scenes, lines, takes);
        IntStream.range(0, characters.size()).forEach(i -> takes.add(made(FilmTake.Kind.CHARACTER,
                characters.get(i).id(), 1, noted(film.characters().get(i).look()))));
        IntStream.range(0, places.size()).forEach(i -> takes.add(made(FilmTake.Kind.PLACE,
                places.get(i).id(), 1, noted(film.places().get(i).look()))));
        for (Film.Line line : lines) {
            takes.add(made(FilmTake.Kind.LINE, line.id(), 1,
                    FilmSituation.row(content, new Item(FilmTake.Kind.LINE, line.id()))));
        }
        for (int i = 0; i < scenes.size(); i++) {
            Scene told = film.scenes().get(i);
            UUID scene = scenes.get(i).id();
            FilmTake picture = made(FilmTake.Kind.PICTURE, scene, 1,
                    noted(it.notes().getOrDefault(i + 1, told.note())));
            takes.add(picture);
            if (shot && told.card() == null) {
                takes.add(Boolean.TRUE.equals(told.failed()) ? failedClip(scene)
                        : made(FilmTake.Kind.CLIP, scene, 1, noted(told.direction())));
            }
            if (told.tried() != null) {
                takes.add(made(FilmTake.Kind.PICTURE, scene, 2,
                        new FilmTake.With(null, null, told.tried(), null, List.of(picture.id()), true)));
            }
        }
        if (film.stage() == Stage.FINISHED) {
            for (Item step : FilmSituation.finishingItems(content)) {
                takes.add(made(step.kind(), id, 1, FilmSituation.toMake(content, step)));
            }
        }
        return content;
    }

    private static UUID known(Map<String, UUID> ids, String name) {
        if (!ids.containsKey(name)) {
            throw new IllegalArgumentException("Nobody and no place in the film is called " + name);
        }
        return ids.get(name);
    }

    private static FilmTake.With noted(String note) {
        return new FilmTake.With(null, null, note);
    }

    private static FilmTake made(FilmTake.Kind kind, UUID item, int number, FilmTake.With with) {
        return new FilmTake(UUID.randomUUID(), kind, item, number, FilmTake.Status.SUCCEEDED, UUID.randomUUID(), null,
                null, new FilmTake.Output("media", "made/" + item + "/" + number + ".bin", "application/octet-stream"),
                kind == FilmTake.Kind.LINE ? 1500 : null, 1L, Films.NOW, Films.NOW, false, with, null);
    }

    private static FilmTake failedClip(UUID scene) {
        return new FilmTake(UUID.randomUUID(), FilmTake.Kind.CLIP, scene, 1, FilmTake.Status.FAILED,
                UUID.randomUUID(), "run_timeout", null, null, null, 0L, Films.NOW, Films.NOW, false, null, null);
    }
}
