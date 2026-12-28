package com.flowcortex.film.application;

import com.flowcortex.film.domain.Captions;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmFrame;
import com.flowcortex.film.domain.FilmPrompts;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunRequest.Source;
import com.flowcortex.workflow.api.SystemRunRequest.Step;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import tools.jackson.databind.json.JsonMapper;

/** The run that makes each item of a film, and the same run with stand-in sources to ask its price. */
final class FilmRunRequests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** A sheet shows the whole figure beside a large face, so it is wide in a film of either frame. */
    private static final String SHEET_ASPECT = "16:9";
    /** Of the height, which is the longer side of an upright film. */
    private static final double PORTRAIT_FONT_PCT = 3.1;
    private static final String PICTURE_SOURCE = "picture";
    private static final String PLACE_SOURCE = "place";
    private static final String NARRATION = "narration";
    /** When a frame is taken for the check of a clip, in percent of its scene. */
    private static final List<Integer> FRAMES_AT_PERCENT = List.of(10, 35, 60, 85);
    /** White, bold, small, at the bottom with a large margin and a dark outline, no word highlight. */
    private static final Map<String, Object> CAPTION_STYLE = Map.of("fontFamily", "Be Vietnam Pro",
            "textColor", "#FFFFFF", "bold", true, "outlineColor", "#000000", "outlineWidth", "medium",
            "position", "bottom", "highlightMode", "off", "maxSyllablesPerLine", 7);

    private FilmRunRequests() {
    }

    /**
     * The run that makes {@code item}; every item its sources come from must be made. {@code voices} is the
     * configured list, for the gender of a line's voice. {@code music} is the sound under a mix, {@code null} for none.
     */
    static SystemRunRequest of(Film.Content content, Item item, UUID takeId, List<Voice> voices, Source music) {
        Film film = content.film();
        return switch (item.kind()) {
            case CHARACTER -> {
                Film.Cast character = find(content.characters(), Film.Cast::id, item.id());
                yield picture(film, "sheet", SHEET_ASPECT, FilmPrompts.characterSheet(style(film), character,
                        madeWith(content, item, takeId).note()), reference(character.referenceId()));
            }
            case PLACE -> {
                Film.Place place = find(content.places(), Film.Place::id, item.id());
                yield picture(film, "place", film.frame(), FilmPrompts.place(style(film), place,
                        madeWith(content, item, takeId).note()), reference(place.referenceId()));
            }
            case PICTURE -> {
                Film.Scene scene = find(content.scenes(), Film.Scene::id, item.id());
                FilmTake.With with = madeWith(content, item, takeId);
                if (FilmTake.previews(with)) {
                    yield preview(content, with);
                }
                List<Source> sources = new ArrayList<>();
                List<FilmPrompts.Look> looks = new ArrayList<>();
                // The sheets in the scene's order, then the place: the very tries recorded on this one.
                for (Item source : FilmSituation.sources(content, item)) {
                    FilmTake used = used(content, source, with);
                    boolean place = source.kind() == FilmTake.Kind.PLACE;
                    sources.add(output(place ? PLACE_SOURCE : "sheet_" + (sources.size() + 1), used));
                    FilmPrompts.Look look = look(content, used);
                    if (look.note() != null) {
                        looks.add(look);
                    }
                }
                yield picture(film, "picture", film.frame(), FilmPrompts.scene(style(film), scene, content.characters(),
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
                FilmTake.With with = madeWith(content, item, takeId);
                yield clip(film, scene.seconds(),
                        json("prompt", FilmPrompts.clip(scene, with.note()), "sourceRevisionId", takeId),
                        output(PICTURE_SOURCE, used(content, new Item(FilmTake.Kind.PICTURE, scene.id()), with)));
            }
            case TRACK -> track(content, madeWith(content, item, takeId));
            case JOIN -> silentJoin(content, madeWith(content, item, takeId));
            case MIX -> mix(content, madeWith(content, item, takeId), music);
            case CUT -> {
                FilmTake.With with = madeWith(content, item, takeId);
                yield film.captioned() ? captions(content, with) : join(content, with);
            }
        };
    }

    /** A change tried on a scene's picture: from exactly the tries it recorded, that picture first. */
    private static SystemRunRequest preview(Film.Content content, FilmTake.With with) {
        List<Source> sources = new ArrayList<>();
        List<FilmPrompts.Look> shown = new ArrayList<>();
        for (UUID id : with.sources()) {
            FilmTake used = find(content.takes(), FilmTake::id, id);
            boolean picture = used.kind() == FilmTake.Kind.PICTURE;
            sources.add(output(picture ? PICTURE_SOURCE
                    : used.kind() == FilmTake.Kind.PLACE ? PLACE_SOURCE : "sheet_" + sources.size(), used));
            if (!picture) {
                shown.add(look(content, used));
            }
        }
        // A new look is told once, with the name of whom it is for.
        boolean told = shown.stream().anyMatch(look -> Objects.equals(look.note(), with.note()));
        return picture(content.film(), "picture", content.film().frame(),
                FilmPrompts.preview(style(content.film()), told ? null : with.note(), shown), sources);
    }

    /** Whom or what a sheet or place shows, with the look it was drawn with. */
    private static FilmPrompts.Look look(Film.Content content, FilmTake used) {
        return new FilmPrompts.Look(used.kind() == FilmTake.Kind.PLACE
                ? find(content.places(), Film.Place::id, used.itemId()).name()
                : find(content.characters(), Film.Cast::id, used.itemId()).name(),
                used.madeWith() == null ? null : used.madeWith().note());
    }

    /** The member's picture a sheet or a place is drawn from, the same one at every try. */
    private static List<Source> reference(UUID pictureId) {
        return pictureId == null ? List.of() : List.of(Source.filmPicture("reference", pictureId));
    }

    /** The run that hears the words in the sound of a line. The words it was read with stay out of the request. */
    static SystemRunRequest hearing(Film.Content content, FilmTake sound) {
        String config = json("language", LineHearing.language(content).code(),
                "runInput", List.of(Map.of("source", "line", "as", "audio")));
        return run(content.film(), new Step("hear", "hear_speech", config), null, List.of(output("line", sound)));
    }

    /** The run that takes four frames of a made clip, near its start and end and in between, as one picture. */
    static SystemRunRequest frames(Film.Content content, FilmTake clip) {
        int seconds = find(content.scenes(), Film.Scene::id, clip.itemId()).seconds();
        String config = json("atMs", FRAMES_AT_PERCENT.stream().map(percent -> seconds * 10 * percent).toList(),
                "runInput", List.of(Map.of("source", "clip", "as", "video")));
        return run(content.film(), new Step("frames", "clip_frames", config), null, List.of(output("clip", clip)));
    }

    /** What the try was taken to be made with. */
    private static FilmTake.With madeWith(Film.Content content, Item item, UUID takeId) {
        return content.takes().stream()
                .filter(take -> take.id().equals(takeId) && take.madeWith() != null)
                .map(FilmTake::madeWith)
                .findFirst().orElseGet(() -> FilmSituation.row(content, item));
    }

    /** The try of a source that a try recorded; the one in use for a try with no record. */
    private static FilmTake used(Film.Content content, Item source, FilmTake.With with) {
        return recorded(content, source, with)
                .orElseThrow(() -> new IllegalStateException("A source is not made: " + source));
    }

    /** As {@link #used}, empty for a source that was neither recorded nor made. */
    private static Optional<FilmTake> recorded(Film.Content content, Item source, FilmTake.With with) {
        List<UUID> recorded = with == null || with.sources() == null ? List.of() : with.sources();
        return FilmSituation.tries(content, source).stream()
                .filter(take -> recorded.contains(take.id()))
                .findFirst().or(() -> FilmSituation.result(content, source));
    }

    /** A request that prices like the run of {@code kind}: its sources are only names, a quote reads none. */
    static SystemRunRequest forPrice(Film film, FilmTake.Kind kind, int references) {
        return switch (kind) {
            // A picture has one price for every shape, so a sheet and a place are asked as one.
            case CHARACTER, PLACE -> picture(film, "picture", SHEET_ASPECT, "price", List.of());
            case PICTURE -> picture(film, "picture", film.frame(), "price", IntStream.range(0, references)
                    .mapToObj(i -> standIn("sheet_" + i))
                    .toList());
            case LINE -> speech(film, "{}");
            case CLIP -> clip(film, 6, "{}", standIn(PICTURE_SOURCE));
            case TRACK -> priced("voices", "timeline_audio");
            case JOIN -> priced("join", "concat_video");
            case MIX -> priced("mix", "compose_dub");
            case CUT -> priced("film", film.captioned() ? "caption_burn" : "concat_video");
        };
    }

    private static SystemRunRequest priced(String name, String type) {
        return new SystemRunRequest("price", List.of(new Step(name, type, "{}")), null, List.of());
    }

    private static Source standIn(String name) {
        return Source.upload(name, new UUID(0, 0));
    }

    private static SystemRunRequest picture(Film film, String name, String aspect, String prompt,
            List<Source> sources) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("model", film.models().imageModel());
        config.put("prompt", prompt);
        config.put("aspectRatio", aspect);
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

    /** The sound of each line that has one, as the try {@code with} recorded it. */
    private static Map<UUID, FilmTake> sounds(Film.Content content, FilmTake.With with) {
        Map<UUID, FilmTake> sounds = new LinkedHashMap<>();
        for (Film.Line line : content.lines()) {
            recorded(content, new Item(FilmTake.Kind.LINE, line.id()), with)
                    .filter(take -> take.durationMs() != null)
                    .ifPresent(take -> sounds.put(line.id(), take));
        }
        return sounds;
    }

    private static Map<UUID, Integer> lengths(Map<UUID, FilmTake> sounds) {
        Map<UUID, Integer> lengths = new LinkedHashMap<>();
        sounds.forEach((line, take) -> lengths.put(line, take.durationMs()));
        return lengths;
    }

    private static int seconds(Film.Content content) {
        return content.scenes().stream().mapToInt(Film.Scene::seconds).sum();
    }

    /** The lines placed on one track as long as the film; its own run, so a failed join does not pay it again. */
    private static SystemRunRequest track(Film.Content content, FilmTake.With with) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>();
        Map<UUID, FilmTake> sounds = sounds(content, with);
        int seconds = seconds(content);
        List<Map<String, Object>> voices = new ArrayList<>();
        List<Map<String, Object>> placements = new ArrayList<>();
        for (LineTrack.Placed placed : LineTrack.place(content.scenes(), content.lines(), lengths(sounds))) {
            String name = "voice_" + (voices.size() + 1);
            String input = "clip_" + (voices.size() + 1);
            sources.add(output(name, sounds.get(placed.lineId())));
            voices.add(Map.of("source", name, "as", input));
            // A line pushed past the end by the ones before it is cut off there; a start beyond it is refused.
            placements.add(Map.of("input", input, "start", Math.min(placed.start(), seconds - 0.1),
                    "speedUp", placed.speedUp()));
        }
        String config = json("runInput", voices, "trackSec", seconds, "clips", placements);
        return run(film, new Step("voices", "timeline_audio", config), null, sources);
    }

    /** The shots in scene order as sources, each under the name it takes in the join. */
    private static List<Map<String, Object>> shots(Film.Content content, FilmTake.With with, List<Source> sources) {
        List<Map<String, Object>> inputs = new ArrayList<>();
        for (Film.Scene scene : content.scenes()) {
            String name = "clip_" + (inputs.size() + 1);
            sources.add(output(name, used(content, FilmSituation.shot(scene), with)));
            inputs.add(Map.of("source", name, "as", name));
        }
        return inputs;
    }

    /** The shots cut to their scenes and joined without their sound; the cards are named with their texts, if any. */
    private static SystemRunRequest silentJoin(Film.Content content, FilmTake.With with) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>();
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("runInput", shots(content, with, sources));
        config.put("fit", "cover");
        config.put("aspectRatio", film.frame());
        config.put("clipSeconds", content.scenes().stream().map(Film.Scene::seconds).toList());
        config.put("dropAudio", true);
        List<Map<String, Object>> cards = IntStream.range(0, content.scenes().size())
                .filter(i -> content.scenes().get(i).card())
                .mapToObj(i -> Map.<String, Object>of("clip", i + 1, "text", content.scenes().get(i).cardText()))
                .toList();
        if (!cards.isEmpty()) {
            config.put("cards", cards);
        }
        return run(film, new Step("join", "concat_video", JSON.writeValueAsString(config)), null, sources);
    }

    /** The voice track, brought to the film's loudness, and the music if any, under the joined picture. */
    private static SystemRunRequest mix(Film.Content content, FilmTake.With with, Source music) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>(List.of(
                output("picture", used(content, new Item(FilmTake.Kind.JOIN, film.id()), with)),
                output("voices", used(content, new Item(FilmTake.Kind.TRACK, film.id()), with))));
        List<Map<String, Object>> inputs = new ArrayList<>(List.of(Map.of("source", "picture", "as", "video"),
                Map.of("source", "voices", "as", "voice")));
        if (music != null) {
            sources.add(music);
            inputs.add(Map.of("source", music.name(), "as", "background"));
        }
        String config = json("runInput", inputs, "durationPolicy", "match_video", "filmMix", true);
        return run(film, new Step("mix", "compose_dub", config), null, sources);
    }

    /**
     * The finished film: the mix with its captions burned in. They show the words of the sounds that the voice track
     * under this mix was made from, at the places it gave them.
     */
    private static SystemRunRequest captions(Film.Content content, FilmTake.With with) {
        Film film = content.film();
        FilmTake mix = used(content, new Item(FilmTake.Kind.MIX, film.id()), with);
        FilmTake track = used(content, new Item(FilmTake.Kind.TRACK, film.id()), mix.madeWith());
        Map<UUID, FilmTake> sounds = sounds(content, track.madeWith());
        Map<UUID, String> words = new LinkedHashMap<>();
        sounds.forEach((line, take) -> words.put(line, take.madeWith() != null ? take.madeWith().words()
                : FilmSituation.row(content, new Item(FilmTake.Kind.LINE, line)).words()));
        Map<UUID, Integer> lengths = lengths(sounds);
        FilmFrame frame = FilmFrame.of(film.frame()).orElseThrow();
        String config = json("runInput", List.of(Map.of("source", "mix", "as", "video")),
                "words", Captions.of(LineTrack.place(content.scenes(), content.lines(), lengths), words, lengths,
                        seconds(content), frame.captionWords()),
                "style", captionStyle(frame), "preview", false);
        return new SystemRunRequest(film.title(), List.of(new Step("film", "caption_burn", config)), film.title(),
                List.of(output("mix", mix)), true);
    }

    /** A wide film keeps the style it always had; an upright one has fewer words a line and smaller letters. */
    private static Map<String, Object> captionStyle(FilmFrame frame) {
        if (frame == FilmFrame.LANDSCAPE) {
            return CAPTION_STYLE;
        }
        Map<String, Object> style = new LinkedHashMap<>(CAPTION_STYLE);
        style.put("maxSyllablesPerLine", frame.captionWords());
        style.put("fontSizePct", PORTRAIT_FONT_PCT);
        return style;
    }

    /**
     * The finished film of the first recipe, which knows no cards: the clips cut to their scenes, under the voice
     * track. The join takes only the narration's sound, so the clips' own sound is dropped; a muted join
     * ({@code dropAudio}) would drop the narration too.
     */
    private static SystemRunRequest join(Film.Content content, FilmTake.With with) {
        Film film = content.film();
        List<Source> sources = new ArrayList<>();
        List<Map<String, Object>> inputs = shots(content, with, sources);
        sources.add(output(NARRATION, used(content, new Item(FilmTake.Kind.TRACK, film.id()), with)));
        inputs.add(Map.of("source", NARRATION, "as", NARRATION));
        String config = json("runInput", inputs, "fit", "cover", "aspectRatio", film.frame(), "durationPolicy",
                "match_video", "clipSeconds", content.scenes().stream().map(Film.Scene::seconds).toList());
        return new SystemRunRequest(film.title(), List.of(new Step("film", "concat_video", config)), film.title(),
                sources, true);
    }

    private static SystemRunRequest run(Film film, Step step, String input, List<Source> sources) {
        return new SystemRunRequest(film.title(), List.of(step), input, sources);
    }

    /** The file of a made try, as a source of another run. */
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
