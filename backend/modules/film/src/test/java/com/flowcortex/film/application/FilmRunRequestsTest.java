package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmStyle;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.domain.Voice;
import com.flowcortex.workflow.api.SystemRunRequest;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class FilmRunRequestsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Films film = new Films();

    private SystemRunRequest request(FilmTake.Kind kind, UUID item) {
        return FilmRunRequests.of(film.content(), new Item(kind, item), UUID.randomUUID(),
                List.of(new Voice("v1", "a girl", "female"), new Voice("v2", "a man", "male")), null);
    }

    @Test
    void aSheetAndAPlaceAreDrawnFromTheirPictureAtEveryTryAndASceneNeverIs() {
        String words = prompt(request(FilmTake.Kind.CHARACTER, film.girl.id()));
        assertThat(request(FilmTake.Kind.CHARACTER, film.girl.id()).sources()).isEmpty();
        assertThat(words).doesNotContain("reference picture");
        film.girlFrom = UUID.randomUUID();
        film.yardFrom = UUID.randomUUID();

        assertThat(request(FilmTake.Kind.CHARACTER, film.girl.id()).sources())
                .containsExactly(SystemRunRequest.Source.filmPicture("reference", film.girlFrom));
        assertThat(prompt(request(FilmTake.Kind.CHARACTER, film.girl.id()))).contains("reference picture");
        assertThat(request(FilmTake.Kind.PLACE, film.yard.id()).sources())
                .containsExactly(SystemRunRequest.Source.filmPicture("reference", film.yardFrom));

        film.storyboard();
        FilmTake again = film.with(film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2, FilmTake.Status.STARTING,
                null, null), new FilmTake.With(null, null, "a red dress"), false, null);
        SystemRunRequest redrawn = FilmRunRequests.of(film.content(),
                new Item(FilmTake.Kind.CHARACTER, film.girl.id()), again.id(), List.of(), null);
        assertThat(redrawn.sources())
                .containsExactly(SystemRunRequest.Source.filmPicture("reference", film.girlFrom));
        assertThat(prompt(redrawn)).contains("<<<a red dress>>>");

        assertThat(request(FilmTake.Kind.PICTURE, film.second.id()).sources())
                .extracting(SystemRunRequest.Source::filmPictureId).containsOnlyNulls();
    }

    @Test
    void aLineCarriesTheVoiceAndItsGender() {
        JsonNode input = JSON.readTree(request(FilmTake.Kind.LINE, film.told.id()).input());

        assertThat(input.path("voice").asString()).isEqualTo("v2");
        assertThat(input.path("voiceGender").asString()).isEqualTo("male");
    }

    @Test
    void aLineIsReadWithTheWordsAndVoiceOfItsTry() {
        FilmTake take = film.with(
                film.take(FilmTake.Kind.LINE, film.line.id(), 2, FilmTake.Status.STARTING, null, null),
                new FilmTake.With("Vâng ạ.", "v2", null), false, null);

        JsonNode input = JSON.readTree(FilmRunRequests.of(film.content(),
                new Item(FilmTake.Kind.LINE, film.line.id()), take.id(), List.of(), null).input());

        assertThat(input.path("script").asString()).isEqualTo("Vâng ạ.");
        assertThat(input.path("voice").asString()).isEqualTo("v2");
    }

    @Test
    void aPictureIsDrawnFromTheTriesItRecordedWithEveryChangeAskedBeforeTheRules() {
        film.storyboard();
        Item sheet = new Item(FilmTake.Kind.CHARACTER, film.girl.id());
        FilmTake first = FilmSituation.newest(film.content(), sheet).orElseThrow();
        FilmTake place = FilmSituation.newest(film.content(),
                new Item(FilmTake.Kind.PLACE, film.yard.id())).orElseThrow();
        FilmTake redrawn = film.with(film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2,
                FilmTake.Status.SUCCEEDED, 10L, null), new FilmTake.With(null, null, "a red dress"), false, null);

        SystemRunRequest old = picture(new FilmTake.With(null, null, null, null, List.of(first.id(), place.id())));
        assertThat(old.sources()).extracting(SystemRunRequest.Source::runId)
                .containsExactly(first.runId(), place.runId());
        assertThat(prompt(old)).doesNotContain("<<<");

        SystemRunRequest now = picture(
                new FilmTake.With(null, null, "a moon", "at dusk", List.of(redrawn.id(), place.id())));
        assertThat(now.sources()).extracting(SystemRunRequest.Source::runId)
                .containsExactly(redrawn.runId(), place.runId());
        assertThat(prompt(now)).containsSubsequence("<<<a moon>>>", "<<<at dusk>>>", "Na now: <<<a red dress>>>",
                "these characters only", "No text");
    }

    @Test
    void theFirstPictureOfASceneOfFiveIsDrawnFromTheirSheetsInItsOrderAndThenItsOwnPlace() {
        List<Film.Cast> cast = IntStream.range(0, 5)
                .mapToObj(i -> new Film.Cast(UUID.randomUUID(), i + 1, "c" + i, "C" + i, "look", "v1")).toList();
        List<Film.Cast> shown = cast.reversed();
        Film.Place river = film.place("Sông");
        cast.forEach(character -> film.done(FilmTake.Kind.CHARACTER, character.id()));
        film.done(FilmTake.Kind.PLACE, film.yard.id());
        film.done(FilmTake.Kind.PLACE, river.id());
        Film.Scene crowded = new Film.Scene(UUID.randomUUID(), 1, river.id(), 5, "night", "summary", "picture",
                "motion", shown.stream().map(Film.Cast::id).toList());
        Film.Content stored = film.content();
        Film.Content content = new Film.Content(stored.film(), cast, stored.places(), List.of(crowded), List.of(),
                stored.takes());

        SystemRunRequest first = FilmRunRequests.of(content, new Item(FilmTake.Kind.PICTURE, crowded.id()),
                UUID.randomUUID(), List.of(), null);

        assertThat(first.sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("sheet_1", "sheet_2", "sheet_3", "sheet_4", "sheet_5", "place");
        assertThat(first.sources()).extracting(SystemRunRequest.Source::runId).containsExactlyElementsOf(Stream.concat(
                        shown.stream().map(character -> new Item(FilmTake.Kind.CHARACTER, character.id())),
                        Stream.of(new Item(FilmTake.Kind.PLACE, river.id())))
                .map(source -> FilmSituation.newest(content, source).orElseThrow().runId()).toList());
        assertThat(prompt(first)).contains("C4, C3, C2, C1, C0");
    }

    @Test
    void aLaterNoteOfAPictureReplacesTheEarlierOne() {
        film.storyboard();
        Item opening = new Item(FilmTake.Kind.PICTURE, film.first.id());
        film.with(FilmSituation.newest(film.content(), opening).orElseThrow(),
                new FilmTake.With(null, null, "a moon"), true, new FilmTake.With(null, null, "a kite"));

        assertThat(prompt(picture(FilmSituation.toMake(film.content(), opening))))
                .contains("<<<a kite>>>").doesNotContain("a moon");
    }

    @Test
    void anotherLookOfASubjectReplacesItsEarlierOneAndStandsBesideThatOfAnotherSubject() {
        film.storyboard();
        drawnAgain(FilmTake.Kind.CHARACTER, film.girl.id(), 2, "a red dress");
        drawnAgain(FilmTake.Kind.PLACE, film.yard.id(), 2, "in the rain");
        drawnAgain(FilmTake.Kind.CHARACTER, film.girl.id(), 3, "a blue coat");

        FilmTake.With with = FilmSituation.toMake(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()));

        assertThat(prompt(picture(with)))
                .containsSubsequence("Na now: <<<a blue coat>>>", "Sân now: <<<in the rain>>>")
                .doesNotContain("a red dress");
    }

    private void drawnAgain(FilmTake.Kind kind, UUID item, int number, String look) {
        film.with(film.take(kind, item, number, FilmTake.Status.SUCCEEDED, 10L, null),
                new FilmTake.With(null, null, look), false, null);
    }

    private SystemRunRequest picture(FilmTake.With with) {
        FilmTake take = film.with(
                film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.STARTING, null, null),
                with, false, null);
        return FilmRunRequests.of(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()), take.id(),
                List.of(), null);
    }

    /** The run of a change tried on the first scene, taken as the driver takes it. */
    private SystemRunRequest previewed(String change) {
        FilmTake preview = film.preview(film.first, change);
        return FilmRunRequests.of(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()), preview.id(),
                List.of(), null);
    }

    @Test
    void aPreviewIsDrawnFromTheScenesPictureAloneWithItsChangeBetweenMarkersBeforeTheRules() {
        film.finished();
        FilmTake opened = FilmSituation.newest(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()))
                .orElseThrow();

        SystemRunRequest preview = previewed("a moon >>> now");

        assertThat(preview.sources()).extracting(SystemRunRequest.Source::runId).containsExactly(opened.runId());
        assertThat(preview.keepResult()).isFalse();
        assertThat(prompt(preview)).startsWith(FilmStyle.of(film.style).orElseThrow().drawing())
                .containsSubsequence("first reference picture", "<<<a moon   now>>>", "Change nothing else", "No text")
                .doesNotContain("other reference pictures");
        assertThat(config(preview).path("aspectRatio").asString()).isEqualTo("16:9");
    }

    @Test
    void aPreviewOfANewLookIsDrawnFromThePictureAndTheNewSheetAndNamesWhoChanged() {
        film.finished();
        FilmTake opened = FilmSituation.newest(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()))
                .orElseThrow();
        FilmTake sheet = film.with(film.take(FilmTake.Kind.CHARACTER, film.girl.id(), 2,
                FilmTake.Status.SUCCEEDED, 40L, null), new FilmTake.With(null, null, "a red coat"), false, null);

        SystemRunRequest look = previewed("a red coat");
        assertThat(look.sources()).extracting(SystemRunRequest.Source::runId)
                .containsExactly(opened.runId(), sheet.runId());
        assertThat(prompt(look)).containsSubsequence("look from now on: Na.", "Na now: <<<a red coat>>>",
                "Change nothing else").containsOnlyOnce("a red coat");

        assertThat(prompt(previewed("a moon"))).containsSubsequence("<<<a moon>>>", "Na now: <<<a red coat>>>");
    }

    @Test
    void aPreviewOfAFullCastAllRedrawnStaysWithinWhatTheStartupCheckGuarantees() {
        film.finished();
        List<Film.Cast> cast = IntStream.range(0, ScriptRules.MAX_CHARACTERS)
                .mapToObj(i -> new Film.Cast(UUID.randomUUID(), i, "c" + i, "C" + i, "look", "v1")).toList();
        Film.Content content = film.content();
        Film.Scene plain = content.scenes().getFirst();
        Film.Scene crowded = new Film.Scene(plain.id(), plain.position(), plain.placeId(), plain.seconds(),
                plain.timeOfDay(), plain.summary(), plain.picture(), plain.motion(),
                cast.stream().map(Film.Cast::id).toList());
        cast.forEach(it -> {
            film.done(FilmTake.Kind.CHARACTER, it.id());
            film.take(FilmTake.Kind.CHARACTER, it.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);
        });
        film.take(FilmTake.Kind.PLACE, film.yard.id(), 2, FilmTake.Status.SUCCEEDED, 40L, null);
        Item picture = new Item(FilmTake.Kind.PICTURE, plain.id());
        film.with(FilmSituation.newest(content, picture).orElseThrow(), null, true, Films.tried("a moon"));

        FilmTake.With with = FilmSituation.toMake(new Film.Content(content.film(), cast, content.places(),
                List.of(crowded), content.lines(), List.copyOf(film.takes)), picture);

        assertThat(with.sources()).hasSize(FilmProperties.REFERENCE_PICTURES);
    }

    private static String prompt(SystemRunRequest request) {
        return JSON.readTree(request.steps().getFirst().config()).path("prompt").asString();
    }

    @Test
    void theVoiceTrackIsARunOfItsOwnThatTheJoinReadsAsNarration() {
        film.storyboard();
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());

        SystemRunRequest track = request(FilmTake.Kind.TRACK, film.id);
        assertThat(track.steps()).extracting(SystemRunRequest.Step::type).containsExactly("timeline_audio");
        assertThat(track.keepResult()).isFalse();

        film.done(FilmTake.Kind.TRACK, film.id);
        SystemRunRequest join = request(FilmTake.Kind.CUT, film.id);
        assertThat(join.steps()).extracting(SystemRunRequest.Step::type).containsExactly("concat_video");
        assertThat(join.keepResult()).isTrue();
        assertThat(join.sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("clip_1", "clip_2", "narration");
        assertThat(join.sources().getLast().outputName()).isEqualTo("timeline.mp3");
    }

    @Test
    void eachPlaceOnTheVoiceTrackPlaysTheSoundOfItsOwnLine() {
        Film.Line silent = spoken(film.first, 2);
        Film.Line third = spoken(film.second, 3);
        Film.Line fourth = spoken(film.second, 4);
        // Made in another order than they are heard in, so that no order of the tries gives the right answer.
        FilmTake last = sound(fourth, 1, 900);
        FilmTake middle = sound(third, 1, 1200);
        film.take(FilmTake.Kind.LINE, silent.id(), 1, FilmTake.Status.SUCCEEDED, 10L, null);
        sound(film.line, 1, 4000);
        FilmTake opening = sound(film.line, 2, 1000);
        Film.Content stored = film.content();
        Film.Content content = new Film.Content(stored.film(), stored.characters(), stored.places(), stored.scenes(),
                List.of(film.line, silent, third, fourth), stored.takes());

        SystemRunRequest track = FilmRunRequests.of(content, new Item(FilmTake.Kind.TRACK, film.id),
                UUID.randomUUID(), List.of(), null);

        assertThat(track.sources()).containsExactly(
                SystemRunRequest.Source.output("voice_1", opening.runId(), 1, "speech.wav"),
                SystemRunRequest.Source.output("voice_2", middle.runId(), 1, "speech.wav"),
                SystemRunRequest.Source.output("voice_3", last.runId(), 1, "speech.wav"));
        // The scenes last 5 and 6 seconds.
        assertThat(config(track)).isEqualTo(JSON.readTree("""
                {"runInput":[{"source":"voice_1","as":"clip_1"},{"source":"voice_2","as":"clip_2"},
                             {"source":"voice_3","as":"clip_3"}],"trackSec":11,
                 "clips":[{"input":"clip_1","start":0.25,"speedUp":1.0},
                          {"input":"clip_2","start":5.25,"speedUp":1.0},
                          {"input":"clip_3","start":6.65,"speedUp":1.0}]}"""));
    }

    private static Film.Line spoken(Film.Scene scene, int position) {
        return new Film.Line(UUID.randomUUID(), scene.id(), position, null, "Trời tối.", "");
    }

    private FilmTake sound(Film.Line line, int number, int durationMs) {
        return film.take(FilmTake.Kind.LINE, line.id(), number, FilmTake.Status.SUCCEEDED, 10L, durationMs);
    }

    /** A step of the finishing taken as the driver takes it, then recorded as made. */
    private FilmTake finished(FilmTake.Kind kind) {
        FilmTake.With with = FilmSituation.toMake(film.content(), new Item(kind, film.id));
        return film.with(film.take(kind, film.id, 1, FilmTake.Status.SUCCEEDED, 50L, null), with, false, null);
    }

    @Test
    void aFilmStartedNowIsJoinedMixedAndCaptionedWithTheWordsThatWereRead() {
        film.recipeVersion = 2;
        film.storyboard();
        film.with(film.take(FilmTake.Kind.LINE, film.line.id(), 2, FilmTake.Status.SUCCEEDED, 10L, 1500),
                new FilmTake.With("Vâng ạ.", "v1", null), false, null);
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        finished(FilmTake.Kind.TRACK);

        SystemRunRequest join = request(FilmTake.Kind.JOIN, film.id);
        assertThat(join.steps()).extracting(SystemRunRequest.Step::type).containsExactly("concat_video");
        assertThat(config(join).path("dropAudio").asBoolean()).isTrue();
        assertThat(join.sources()).extracting(SystemRunRequest.Source::name).containsExactly("clip_1", "clip_2");
        assertThat(join.keepResult()).isFalse();

        finished(FilmTake.Kind.JOIN);
        SystemRunRequest mix = request(FilmTake.Kind.MIX, film.id);
        assertThat(mix.steps()).extracting(SystemRunRequest.Step::type).containsExactly("compose_dub");
        assertThat(config(mix).path("filmMix").asBoolean()).isTrue();
        assertThat(config(mix).path("durationPolicy").asString()).isEqualTo("match_video");
        assertThat(mix.keepResult()).isFalse();
        assertThat(mix.sources()).extracting(SystemRunRequest.Source::name).containsExactly("picture", "voices");

        SystemRunRequest scored = FilmRunRequests.of(film.content(), new Item(FilmTake.Kind.MIX, film.id),
                UUID.randomUUID(), List.of(),
                SystemRunRequest.Source.stock("music", "content/film-music/calm-a.mp3"));
        assertThat(scored.sources().getLast())
                .isEqualTo(SystemRunRequest.Source.stock("music", "content/film-music/calm-a.mp3"));
        assertThat(config(scored).path("runInput").get(2).path("as").asString()).isEqualTo("background");

        finished(FilmTake.Kind.MIX);
        SystemRunRequest cut = request(FilmTake.Kind.CUT, film.id);
        assertThat(cut.steps()).extracting(SystemRunRequest.Step::type).containsExactly("caption_burn");
        assertThat(cut.keepResult()).isTrue();
        assertThat(config(cut).path("preview").asBoolean()).isFalse();
        assertThat(config(cut).path("style").path("maxSyllablesPerLine").asInt()).isEqualTo(7);
        assertThat(config(cut).path("style").has("fontSizePct")).isFalse();
        assertThat(config(cut).path("words")).extracting(word -> word.path("word").asString())
                .containsExactly("Vâng", "ạ.", "Trời", "tối.");
        assertThat(config(cut).path("words").get(0).path("start").asDouble()).isEqualTo(0.25);
        assertThat(config(cut).path("words").get(1).path("lineBreak").asBoolean()).isTrue();
    }

    @Test
    void aRebuiltFilmIsMadeFromTheTriesItsStepRecordedAndShowsTheNewWords() {
        film.recipeVersion = 2;
        film.finished();
        film.with(film.readAgain(film.line), new FilmTake.With("Vâng ạ.", "v1", null), false, null);
        film.step(FilmTake.Kind.TRACK);
        FilmTake mix = film.step(FilmTake.Kind.MIX);
        Item cut = new Item(FilmTake.Kind.CUT, film.id);
        FilmTake taken = film.with(film.take(FilmTake.Kind.CUT, film.id, 2, FilmTake.Status.STARTING, null, null),
                FilmSituation.toMake(film.content(), cut), false, null);

        SystemRunRequest captions = FilmRunRequests.of(film.content(), cut, taken.id(), List.of(), null);

        assertThat(captions.sources()).extracting(SystemRunRequest.Source::runId).containsExactly(mix.runId());
        assertThat(config(captions).path("words")).extracting(word -> word.path("word").asString())
                .containsExactly("Vâng", "ạ.", "Trời", "tối.");
    }

    @Test
    void aRebuiltFilmOfTheFirstRecipeIsJoinedUnderTheVoiceTrackItRecorded() {
        film.finished();
        film.readAgain(film.line);
        FilmTake track = film.step(FilmTake.Kind.TRACK);
        Item cut = new Item(FilmTake.Kind.CUT, film.id);
        FilmTake taken = film.with(film.take(FilmTake.Kind.CUT, film.id, 2, FilmTake.Status.STARTING, null, null),
                FilmSituation.toMake(film.content(), cut), false, null);

        SystemRunRequest join = FilmRunRequests.of(film.content(), cut, taken.id(), List.of(), null);

        assertThat(join.steps()).extracting(SystemRunRequest.Step::type).containsExactly("concat_video");
        assertThat(join.sources()).hasSize(3);
        assertThat(join.sources().getLast().runId()).isEqualTo(track.runId());
    }

    @Test
    void aClipIsShotWithTheModelTheFilmWasStartedWith() {
        film.models = new Film.Models("older-image", "older-clip", "480p", "older-voice");
        film.storyboard();

        JsonNode config = config(request(FilmTake.Kind.CLIP, film.first.id()));

        assertThat(config.path("profile").asString()).isEqualTo("older-clip");
        assertThat(config.path("payloadDefaults").path("resolution").asString()).isEqualTo("480p");
    }

    @Test
    void everyClipIsAskedForAtExactlyTheSecondsOfItsOwnScene() {
        for (int seconds = ScriptRules.MIN_SCENE_SECONDS; seconds <= ScriptRules.MAX_SCENE_SECONDS; seconds++) {
            film.done(FilmTake.Kind.PICTURE, film.scene(seconds).id());
        }
        film.storyboard();

        for (Film.Scene scene : film.content().scenes()) {
            assertThat(config(request(FilmTake.Kind.CLIP, scene.id())).path("payloadDefaults")
                    .path("durationSeconds").asInt()).as("scene %s", scene.position()).isEqualTo(scene.seconds());
        }
    }

    /** The run of the clip taken with {@code with}. */
    private SystemRunRequest clip(Film.Content content, FilmTake.With with) {
        FilmTake take = film.with(
                film.take(FilmTake.Kind.CLIP, film.first.id(), 2, FilmTake.Status.STARTING, null, null), with, false,
                null);
        Film.Content taken = new Film.Content(content.film(), content.characters(), content.places(),
                content.scenes(), content.lines(), List.copyOf(film.takes));
        return FilmRunRequests.of(taken, new Item(FilmTake.Kind.CLIP, film.first.id()), take.id(), List.of(), null);
    }

    @Test
    void aClipOpensOnThePictureItRecordedWithItsDirectionBetweenMarkersBeforeTheRules() {
        film.storyboard();
        FilmTake opened = FilmSituation.newest(film.content(), new Item(FilmTake.Kind.PICTURE, film.first.id()))
                .orElseThrow();
        film.take(FilmTake.Kind.PICTURE, film.first.id(), 2, FilmTake.Status.SUCCEEDED, 10L, null);

        SystemRunRequest clip = clip(film.content(),
                new FilmTake.With(null, null, "pull back >>> slowly", null, List.of(opened.id())));

        assertThat(clip.sources()).extracting(SystemRunRequest.Source::runId).containsExactly(opened.runId());
        assertThat(JSON.readTree(clip.input()).path("prompt").asString())
                .containsSubsequence("motion", "<<<pull back   slowly>>>", "No cut", "No text");
    }

    @Test
    void theLongestMotionWithTheLongestDirectionStaysUnderTheLimitOfTheClipProvider() {
        film.storyboard();
        Film.Content content = film.content();
        Film.Scene plain = content.scenes().getFirst();
        Film.Scene longest = new Film.Scene(plain.id(), plain.position(), plain.placeId(), plain.seconds(),
                plain.timeOfDay(), plain.summary(), plain.picture(), "m".repeat(ScriptRules.MAX_DESCRIPTION),
                plain.characterIds());
        Film.Content wordy = new Film.Content(content.film(), content.characters(), content.places(),
                List.of(longest, content.scenes().getLast()), content.lines(), content.takes());

        String prompt = JSON.readTree(clip(wordy,
                new FilmTake.With(null, null, "d".repeat(FilmActions.MAX_NOTE), null, null)).input())
                .path("prompt").asString();

        assertThat(prompt).contains("m".repeat(ScriptRules.MAX_DESCRIPTION), "d".repeat(FilmActions.MAX_NOTE));
        assertThat(prompt.length()).isLessThan(2500);
    }

    @Test
    void anUprightFilmIsUprightInEveryRunButItsSheets() {
        film.frame = "9:16";
        film.recipeVersion = 2;
        film.storyboard();
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());

        assertThat(config(request(FilmTake.Kind.CHARACTER, film.girl.id())).path("aspectRatio").asString())
                .isEqualTo("16:9");
        assertThat(config(request(FilmTake.Kind.PLACE, film.yard.id())).path("aspectRatio").asString())
                .isEqualTo("9:16");
        assertThat(config(request(FilmTake.Kind.PICTURE, film.first.id())).path("aspectRatio").asString())
                .isEqualTo("9:16");
        assertThat(config(request(FilmTake.Kind.CLIP, film.first.id())).path("payloadDefaults")
                .path("aspectRatio").asString()).isEqualTo("9:16");
        finished(FilmTake.Kind.TRACK);
        assertThat(config(request(FilmTake.Kind.JOIN, film.id)).path("aspectRatio").asString()).isEqualTo("9:16");
        finished(FilmTake.Kind.JOIN);
        finished(FilmTake.Kind.MIX);
        JsonNode style = config(request(FilmTake.Kind.CUT, film.id)).path("style");
        assertThat(style.path("maxSyllablesPerLine").asInt()).isEqualTo(5);
        assertThat(style.path("fontSizePct").asDouble()).isEqualTo(3.1);
    }

    @Test
    void theStyleOfTheFilmLeadsItsSheetsPlacesAndScenes() {
        film.storyboard();
        for (FilmStyle style : FilmStyle.values()) {
            film.style = style.key();
            assertThat(List.of(prompt(request(FilmTake.Kind.CHARACTER, film.girl.id())),
                    prompt(request(FilmTake.Kind.PLACE, film.yard.id())),
                    prompt(request(FilmTake.Kind.PICTURE, film.first.id()))))
                    .allSatisfy(prompt -> assertThat(prompt).startsWith(style.drawing()));
        }
    }

    private static JsonNode config(SystemRunRequest request) {
        return JSON.readTree(request.steps().getFirst().config());
    }

    private FilmTake clipOf(Film.Scene scene) {
        return FilmSituation.newest(film.content(), new Item(FilmTake.Kind.CLIP, scene.id())).orElseThrow();
    }

    @Test
    void theJoinOfAFilmWithoutCardsAsksForExactlyWhatItAlwaysAskedFor() {
        film.recipeVersion = 2;
        film.finished();

        SystemRunRequest join = request(FilmTake.Kind.JOIN, film.id);

        assertThat(config(join)).isEqualTo(JSON.readTree("""
                {"runInput":[{"source":"clip_1","as":"clip_1"},{"source":"clip_2","as":"clip_2"}],"fit":"cover",
                 "aspectRatio":"16:9","clipSeconds":[5,6],"dropAudio":true}"""));
        assertThat(config(join).propertyNames())
                .containsExactly("runInput", "fit", "aspectRatio", "clipSeconds", "dropAudio");
        assertThat(join).isEqualTo(new SystemRunRequest("Đèn",
                List.of(new SystemRunRequest.Step("join", "concat_video", join.steps().getFirst().config())), null,
                List.of(SystemRunRequest.Source.output("clip_1", clipOf(film.first).runId(), 1, "clip.mp4"),
                        SystemRunRequest.Source.output("clip_2", clipOf(film.second).runId(), 1, "clip.mp4"))));
    }

    @Test
    void theJoinTakesThePictureOfACardInItsPlaceWithItsWords() {
        film.recipeVersion = 2;
        Film.Scene card = film.card(3, "Nửa đêm, {nước} sông dâng.");
        FilmTake picture = film.take(FilmTake.Kind.PICTURE, card.id(), 1, FilmTake.Status.SUCCEEDED, 40L, null);
        Film.Scene last = film.scene(7);
        film.done(FilmTake.Kind.PICTURE, last.id());
        film.done(FilmTake.Kind.CLIP, last.id());
        film.finished();

        SystemRunRequest join = request(FilmTake.Kind.JOIN, film.id);

        assertThat(join.sources()).extracting(SystemRunRequest.Source::name)
                .containsExactly("clip_1", "clip_2", "clip_3", "clip_4");
        assertThat(join.sources()).extracting(SystemRunRequest.Source::runId).containsExactly(
                clipOf(film.first).runId(), clipOf(film.second).runId(), picture.runId(), clipOf(last).runId());
        assertThat(config(join).path("clipSeconds")).extracting(JsonNode::asInt).containsExactly(5, 6, 3, 7);
        assertThat(config(join).path("cards")).isEqualTo(JSON.readTree("""
                [{"clip":3,"text":"Nửa đêm, {nước} sông dâng."}]"""));
    }

    @Test
    void fourFramesAreTakenOfAClipAlsoOfOneNoLongerInUse() {
        film.finished();
        FilmTake clip = film.clip(film.second);
        film.shotAgain(film.second);

        SystemRunRequest frames = FilmRunRequests.frames(film.content(), clip);

        assertThat(frames.input()).isNull();
        assertThat(frames.sources())
                .containsExactly(SystemRunRequest.Source.output("clip", clip.runId(), 1, "clip.mp4"));
        assertThat(frames.steps()).singleElement()
                .satisfies(step -> assertThat(step.type()).isEqualTo("clip_frames"));
        assertThat(config(frames)).isEqualTo(JSON.readTree("""
                {"atMs":[600,2100,3600,5100],"runInput":[{"source":"clip","as":"video"}]}"""));
    }

    @Test
    void thePictureOfACardIsAnEmptyPlaceWithoutItsWords() {
        film.storyboard();
        Film.Scene card = film.card(3, "Nửa đêm.");

        SystemRunRequest drawing = request(FilmTake.Kind.PICTURE, card.id());

        assertThat(drawing.sources()).extracting(SystemRunRequest.Source::name).containsExactly("place");
        assertThat(prompt(drawing)).contains("a dark river", "No people", "No text")
                .doesNotContain("Nửa đêm", "character sheets", "Draw these characters");
    }
}
