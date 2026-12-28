package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmPrompts;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunRequest.Source;
import com.flowcortex.workflow.api.SystemRunRequest.Step;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.IntStream;
import tools.jackson.databind.json.JsonMapper;

/** The run that makes each item of a film, and the same run with stand-in sources to ask its price. */
final class FilmRunRequests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Pictures, and the finished film, are 16:9 in this recipe. */
    private static final String ASPECT = "16:9";
    private static final String PICTURE_SOURCE = "picture";
    private static final String PLACE_SOURCE = "place";
    private static final String NARRATION = "narration";

    private FilmRunRequests() {
    }

    /**
     * The run that makes {@code item}; every item its sources come from must be made. {@code voices} is the
     * configured list, for the gender of a line's voice.
     */
    static SystemRunRequest of(Film.Content content, Item item, UUID takeId, List<Voice> voices) {
        Film film = content.film();
        BiFunction<String, Item, Source> made = (name, source) -> output(content, name, source);
        return switch (item.kind()) {
            case CHARACTER -> {
                Film.Cast character = find(content.characters(), Film.Cast::id, item.id());
                yield picture(film, "sheet", FilmPrompts.characterSheet(style(film), character,
                        madeWith(content, item, takeId).note()), List.of());
            }
            case PLACE -> {
                Film.Place place = find(content.places(), Film.Place::id, item.id());
                yield picture(film, "place", FilmPrompts.place(style(film), place,
                        madeWith(content, item, takeId).note()), List.of());
            }
            case PICTURE -> {
                Film.Scene scene = find(content.scenes(), Film.Scene::id, item.id());
                FilmTake.With with = madeWith(content, item, takeId);
                List<Source> sources = new ArrayList<>();
                List<FilmPrompts.Look> looks = new ArrayList<>();
                // The sheets in the scene's order, then the place: the very tries recorded on this one.
                for (Item source : FilmSituation.sources(content, item)) {
                    FilmTake used = used(content, source, with);
                    boolean place = source.kind() == FilmTake.Kind.PLACE;
                    sources.add(output(place ? PLACE_SOURCE : "sheet_" + (sources.size() + 1), used));
                    String note = used.madeWith() == null ? null : used.madeWith().note();
                    if (note != null) {
                        looks.add(new FilmPrompts.Look(place
                                ? find(content.places(), Film.Place::id, source.id()).name()
                                : find(content.characters(), Film.Cast::id, source.id()).name(), note));
                    }
                }
                yield picture(film, "picture", FilmPrompts.scene(style(film), scene, content.characters(),
                        with.note(), with.all(), looks), sources);
            }
            case LINE -> {
                FilmTake.With with = madeWith(content, item, takeId);
                String voice = with.voice();
                Map<String, Object> input = new LinkedHashMap<>();
                input.put("script", with.words());
                input.put("voice", voice);
                // For a speech engine that does not know the name; left out for a voice no longer configured.
                voices.stream().filter(configured -> configured.id().equals(voice)).findFirst()
                        .ifPresent(configured -> input.put("voiceGender", configured.gender()));
                input.put("sourceRevisionId", takeId);
                yield speech(film, JSON.writeValueAsString(input));
            }
            case CLIP -> {
                Film.Scene scene = find(content.scenes(), Film.Scene::id, item.id());
                yield clip(film, scene.seconds(),
                        json("prompt", FilmPrompts.clip(scene), "sourceRevisionId", takeId),
                        made.apply(PICTURE_SOURCE, new Item(FilmTake.Kind.PICTURE, scene.id())));
            }
            case TRACK -> track(content);
            case CUT -> join(content);
        };
    }

    /** What the try was taken to be made with. */
    private static FilmTake.With madeWith(Film.Content content, Item item, UUID takeId) {
        return content.takes().stream()
                .filter(take -> take.id().equals(takeId) && take.madeWith() != null)
                .map(FilmTake::madeWith)
                .findFirst().orElseGet(() -> FilmSituation.row(content, item));
    }

    /** The try of a source that a picture's try recorded; the one in use for a try with no record. */
    private static FilmTake used(Film.Content content, Item source, FilmTake.With with) {
        List<UUID> recorded = with.sources() == null ? List.of() : with.sources();
        return FilmSituation.tries(content, source).stream()
                .filter(take -> recorded.contains(take.id()))
                .findFirst().orElseGet(() -> resultOf(content, source));
    }

    /** A request that prices like the run of {@code kind}: its sources are only names, a quote reads none. */
    static SystemRunRequest forPrice(Film film, FilmTake.Kind kind, int references) {
        return switch (kind) {
            case CHARACTER, PLACE -> picture(film, "picture", "price", List.of());
            case PICTURE -> picture(film, "picture", "price", IntStream.range(0, references)
                    .mapToObj(i -> standIn("sheet_" + i))
                    .toList());
            case LINE -> speech(film, "{}");
            case CLIP -> clip(film, 6, "{}", standIn(PICTURE_SOURCE));
            case TRACK -> new SystemRunRequest("price", List.of(new Step("voices", "timeline_audio", "{}")), null,
                    List.of());
            case CUT -> new SystemRunRequest("price", List.of(new Step("film", "concat_video", "{}")), null,
                    List.of());
        };
    }

    private static Source standIn(String name) {
        return Source.upload(name, new UUID(0, 0));
    }

    private static SystemRunRequest picture(Film film, String name, String prompt, List<Source> sources) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("model", film.models().imageModel());
        config.put("prompt", prompt);
        config.put("aspectRatio", ASPECT);
        if (!sources.isEmpty()) {
            config.put("runInput", sources.stream().map(Source::name).toList());
        }
        return run(film, new Step(name, "image.gen", JSON.writeValueAsString(config)), null, sources);
    }

    private static SystemRunRequest speech(Film film, String input) {
        return run(film, new Step("voice", "generate_speech", json("profile", film.models().speechProfile())), input,
                List.of());
    }

    private static SystemRunRequest clip(Film film, int seconds, String input, Source picture) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("durationSeconds", seconds);
        defaults.put("resolution", film.models().videoResolution());
        defaults.put("aspectRatio", film.frame());
        defaults.put("fitFirstFrame", true);
        defaults.put("firstFrameKey", "image");
        String config = json("profile", film.models().videoProfile(), "runInput", picture.name(),
                "payloadDefaults", defaults);
        return run(film, new Step("clip", "generate_video", config), input, List.of(picture));
    }

    /** The lines placed on one track as long as the film; its own run, so a failed join does not pay it again. */
    private static SystemRunRequest track(Film.Content content) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>();
        Map<UUID, Integer> sounds = new LinkedHashMap<>();
        for (Film.Line line : content.lines()) {
            FilmSituation.result(content, new Item(FilmTake.Kind.LINE, line.id()))
                    .filter(take -> take.durationMs() != null)
                    .ifPresent(take -> sounds.put(line.id(), take.durationMs()));
        }
        int seconds = content.scenes().stream().mapToInt(Film.Scene::seconds).sum();
        List<Map<String, Object>> voices = new ArrayList<>();
        List<Map<String, Object>> placements = new ArrayList<>();
        for (LineTrack.Placed placed : LineTrack.place(content.scenes(), content.lines(), sounds)) {
            String name = "voice_" + (voices.size() + 1);
            String input = "clip_" + (voices.size() + 1);
            sources.add(output(content, name, new Item(FilmTake.Kind.LINE, placed.lineId())));
            voices.add(Map.of("source", name, "as", input));
            // A line pushed past the end by the ones before it is cut off there; a start beyond it is refused.
            placements.add(Map.of("input", input, "start", Math.min(placed.start(), seconds - 0.1),
                    "speedUp", placed.speedUp()));
        }
        String config = json("runInput", voices, "trackSec", seconds, "clips", placements);
        return run(film, new Step("voices", "timeline_audio", config), null, sources);
    }

    /**
     * The finished film: the clips cut to their scenes, under the voice track. The join takes only the narration's
     * sound, so the clips' own sound is dropped; a muted join ({@code dropAudio}) would drop the narration too.
     */
    private static SystemRunRequest join(Film.Content content) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>();
        List<Map<String, Object>> inputs = new ArrayList<>();
        for (Film.Scene scene : content.scenes()) {
            String name = "clip_" + (inputs.size() + 1);
            sources.add(output(content, name, new Item(FilmTake.Kind.CLIP, scene.id())));
            inputs.add(Map.of("source", name, "as", name));
        }
        sources.add(output(content, NARRATION, new Item(FilmTake.Kind.TRACK, film.id())));
        inputs.add(Map.of("source", NARRATION, "as", NARRATION));
        String config = json("runInput", inputs, "fit", "cover", "aspectRatio", film.frame(), "durationPolicy",
                "match_video", "clipSeconds", content.scenes().stream().map(Film.Scene::seconds).toList());
        return new SystemRunRequest(film.title(), List.of(new Step("film", "concat_video", config)), film.title(),
                sources, true);
    }

    private static SystemRunRequest run(Film film, Step step, String input, List<Source> sources) {
        return new SystemRunRequest(film.title(), List.of(step), input, sources);
    }

    /** The file of the item's newest result, as a source of another run. */
    private static Source output(Film.Content content, String name, Item item) {
        return output(name, resultOf(content, item));
    }

    private static FilmTake resultOf(Film.Content content, Item item) {
        return FilmSituation.result(content, item)
                .orElseThrow(() -> new IllegalStateException("A source is not made: " + item));
    }

    private static Source output(String name, FilmTake take) {
        String key = take.output().objectKey();
        // An item's own run has one step.
        return Source.output(name, take.runId(), 1, key.substring(key.lastIndexOf('/') + 1));
    }

    private static <T> T find(List<T> list, java.util.function.Function<T, UUID> id, UUID wanted) {
        return list.stream().filter(entry -> id.apply(entry).equals(wanted)).findFirst().orElseThrow();
    }

    private static FilmStyle style(Film film) {
        return FilmStyle.of(film.style()).orElseThrow();
    }

    /** A JSON object of the given keys and values, in their order. */
    private static String json(Object... keysAndValues) {
        Map<String, Object> object = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            object.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return JSON.writeValueAsString(object);
    }
}
