package com.flowcortex.film.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** A written film of two scenes, one character and one place, to which a test adds tries. */
public final class Films {

    public static final Instant NOW = Instant.parse("2026-12-24T08:00:00Z");

    public final UUID id = UUID.randomUUID();
    public final UUID owner = UUID.randomUUID();
    public final Film.Cast girl = new Film.Cast(UUID.randomUUID(), 1, "girl", "Na", "A girl", "v1");
    public final Film.Place yard = new Film.Place(UUID.randomUUID(), 1, "yard", "Sân", "A yard");
    public final Film.Scene first = scene(1, 5);
    public final Film.Scene second = scene(2, 6);
    public final Film.Line line = new Film.Line(UUID.randomUUID(), first.id(), 1, girl.id(), "Dạ.", "");
    public final Film.Line told = new Film.Line(UUID.randomUUID(), second.id(), 2, null, "Trời tối.", "");
    public final List<FilmTake> takes = new ArrayList<>();
    public final List<LineHearing> hearings = new ArrayList<>();
    public final List<SceneCheck> checks = new ArrayList<>();

    public Film.ScriptState scriptState = Film.ScriptState.WRITTEN;
    public Long ceiling = 1000L;
    public Long shootAgreed;
    public Instant turnSince;
    /** When the tries added from now on start and end. */
    public Instant now = NOW;
    /** A film of the first recipe, finished in two steps, until a test says otherwise. */
    public int recipeVersion = 1;
    public String musicTrack;
    public Instant deletedAt;
    public UUID ownMusic;
    public boolean ownMusicGone;
    /** The member's pictures the character and the place are drawn from. */
    public UUID girlFrom;
    public UUID yardFrom;
    public Film.Models models = new Film.Models("nano-banana-2-lite", "vertical_ad_clip_v2", "720p", "vi_voice_v1");
    public String style = "3d";
    public String frame = "16:9";
    private final List<Film.Scene> more = new ArrayList<>();
    private final List<Film.Place> otherPlaces = new ArrayList<>();

    /** A further scene without a line, after the two. */
    public Film.Scene scene(int seconds) {
        Film.Scene scene = scene(3 + more.size(), seconds);
        more.add(scene);
        return scene;
    }

    /** A place that no scene shows yet. */
    public Film.Place place(String name) {
        Film.Place place = new Film.Place(UUID.randomUUID(), 2 + otherPlaces.size(), name, name, "A place");
        otherPlaces.add(place);
        return place;
    }

    /** A further scene that is a card, in the yard. */
    public Film.Scene card(int seconds, String text) {
        return card(yard, seconds, text);
    }

    public Film.Scene card(Film.Place place, int seconds, String text) {
        Film.Scene card = new Film.Scene(UUID.randomUUID(), 3 + more.size(), place.id(), seconds, "night", "summary",
                "a dark river", "", List.of(), text);
        more.add(card);
        return card;
    }

    private Film.Scene scene(int position, int seconds) {
        return new Film.Scene(UUID.randomUUID(), position, yard.id(), seconds, "night", "summary", "picture",
                "motion", List.of(girl.id()));
    }

    public Film.Content content() {
        Film film = new Film(id, owner, "Đèn", new Film.Input("s", "", null, null), style, frame,
                models, recipeVersion, ceiling, scriptState, "v2", List.of(),
                scriptState == Film.ScriptState.FAILED ? "writer_busy" : null, null, shootAgreed, shootAgreed == null ? null : NOW,
                NOW, NOW, turnSince, musicTrack, deletedAt, ownMusic, ownMusicGone);
        return new Film.Content(film,
                List.of(new Film.Cast(girl.id(), 1, girl.key(), girl.name(), girl.look(), girl.voice(), girlFrom)),
                Stream.concat(Stream.of(new Film.Place(yard.id(), 1, yard.key(), yard.name(), yard.look(), yardFrom)),
                        otherPlaces.stream()).toList(),
                Stream.concat(Stream.of(first, second), more.stream()).toList(), List.of(line, told),
                List.copyOf(takes), List.copyOf(hearings), List.copyOf(checks));
    }

    /** The clip in use of the scene. */
    public FilmTake clip(Film.Scene scene) {
        return FilmSituation.result(content(), new FilmSituation.Item(FilmTake.Kind.CLIP, scene.id())).orElseThrow();
    }

    /** The clip asked for once at {@code askedAt}, with a run and without a result. */
    public SceneCheck checking(FilmTake clip, Instant askedAt) {
        return checked(new SceneCheck(clip.id(), askedAt, 1, UUID.randomUUID(), null, 0, null, null));
    }

    /** The clip asked for once with these findings; {@code null} when it could not be judged. */
    public SceneCheck checked(FilmTake clip, List<SceneCheck.Finding> findings) {
        return checked(new SceneCheck(clip.id(), NOW, 1, UUID.randomUUID(), null, 0, NOW, findings));
    }

    /** Stores the check in place of an earlier one of the same clip. */
    public SceneCheck checked(SceneCheck check) {
        checks.removeIf(other -> other.takeId().equals(check.takeId()));
        checks.add(check);
        return check;
    }

    /** The sound in use of the line. */
    public FilmTake sound(Film.Line spoken) {
        return FilmSituation.result(content(), new FilmSituation.Item(FilmTake.Kind.LINE, spoken.id()))
                .orElseThrow();
    }

    /** An open hearing of the line's sound in use. */
    public LineHearing hearing(Film.Line spoken, Instant startedAt) {
        return heard(new LineHearing(sound(spoken).id(), UUID.randomUUID(), startedAt, null, null, null));
    }

    /** The line's sound in use heard as these words. */
    public LineHearing heardAs(Film.Line spoken, String words) {
        List<LineHearing.Word> heard = Stream.of(words.split(" ")).filter(word -> !word.isEmpty())
                .map(word -> new LineHearing.Word(word, 0, 100)).toList();
        return heard(new LineHearing(sound(spoken).id(), UUID.randomUUID(), now, now, null, heard));
    }

    /** Stores the hearing in place of an earlier one of the same sound. */
    public LineHearing heard(LineHearing hearing) {
        hearings.removeIf(other -> other.takeId().equals(hearing.takeId()));
        hearings.add(hearing);
        return hearing;
    }

    public FilmTake take(FilmTake.Kind kind, UUID item, int number, FilmTake.Status status, Long credits,
            Integer durationMs) {
        UUID run = UUID.randomUUID();
        FilmTake.Output output = status != FilmTake.Status.SUCCEEDED ? null
                : new FilmTake.Output("media", "runs/" + run + "/steps/1/attempts/1/" + switch (kind) {
                    case CHARACTER, PLACE, PICTURE -> "image-1.png";
                    case LINE -> "speech.wav";
                    case CLIP -> "clip.mp4";
                    case TRACK -> "timeline.mp3";
                    case JOIN, MIX, CUT -> "video.mp4";
                }, "application/octet-stream");
        FilmTake take = new FilmTake(UUID.randomUUID(), kind, item, number, status,
                status == FilmTake.Status.STARTING ? null : run,
                status == FilmTake.Status.FAILED ? "run_timeout" : null, null, output, durationMs, credits, now,
                status == FilmTake.Status.STARTING || status == FilmTake.Status.RUNNING ? null : now, false, null,
                null);
        takes.add(take);
        return take;
    }

    /** A failed try with this code; {@code run} false for one that never got a run, {@code again} after a press. */
    public FilmTake failed(FilmTake.Kind kind, UUID item, int number, String code, boolean run, boolean again) {
        FilmTake take = new FilmTake(UUID.randomUUID(), kind, item, number, FilmTake.Status.FAILED,
                run ? UUID.randomUUID() : null, code, null, null, null, 0L, now, now, again, null, null);
        takes.add(take);
        return take;
    }

    /** A try failed by one server while another was starting its run. */
    public FilmTake givenUpWithARun(FilmTake.Kind kind, UUID item) {
        FilmTake take = new FilmTake(UUID.randomUUID(), kind, item, 1, FilmTake.Status.FAILED, UUID.randomUUID(),
                "insufficient_credits", null, null, null, null, NOW, null, false, null, null);
        takes.add(take);
        return take;
    }

    /** The same try, made with {@code madeWith}, followed by a press for {@code asked} when {@code again}. */
    public FilmTake with(FilmTake take, FilmTake.With madeWith, boolean again, FilmTake.With asked) {
        FilmTake changed = new FilmTake(take.id(), take.kind(), take.itemId(), take.tryNumber(), take.status(),
                take.runId(), take.failureCode(), take.failureMessage(), take.output(), take.durationMs(),
                take.credits(), take.createdAt(), take.finishedAt(), again, madeWith, asked, take.chosenOver());
        takes.set(takes.indexOf(take), changed);
        return changed;
    }

    public void done(FilmTake.Kind kind, UUID item) {
        take(kind, item, 1, FilmTake.Status.SUCCEEDED, 10L, kind == FilmTake.Kind.LINE ? 1500 : null);
    }

    /** Every item of the storyboard made. */
    public Films storyboard() {
        done(FilmTake.Kind.CHARACTER, girl.id());
        done(FilmTake.Kind.PLACE, yard.id());
        done(FilmTake.Kind.PICTURE, first.id());
        done(FilmTake.Kind.PICTURE, second.id());
        done(FilmTake.Kind.LINE, line.id());
        done(FilmTake.Kind.LINE, told.id());
        return this;
    }

    private int next(FilmTake.Kind kind, UUID item) {
        return FilmSituation.newest(content(), new FilmSituation.Item(kind, item))
                .map(take -> take.tryNumber() + 1).orElse(1);
    }

    /** The next try of a finishing step, made from what is in use, as the driver takes it. */
    public FilmTake step(FilmTake.Kind kind) {
        FilmTake.With with = FilmSituation.toMake(content(), new FilmSituation.Item(kind, id));
        return with(take(kind, id, next(kind, id), FilmTake.Status.SUCCEEDED, 50L, null), with, false, null);
    }

    /** Every part of the film made, the finishing in the steps of its recipe. */
    public Films finished() {
        storyboard();
        shootAgreed = 1000L;
        done(FilmTake.Kind.CLIP, first.id());
        done(FilmTake.Kind.CLIP, second.id());
        step(FilmTake.Kind.TRACK);
        if (recipeVersion > 1) {
            step(FilmTake.Kind.JOIN);
            step(FilmTake.Kind.MIX);
        }
        step(FilmTake.Kind.CUT);
        return this;
    }

    /** The line read once more, a minute after everything made so far. */
    public FilmTake readAgain(Film.Line spoken) {
        now = now.plusSeconds(60);
        return take(FilmTake.Kind.LINE, spoken.id(), next(FilmTake.Kind.LINE, spoken.id()),
                FilmTake.Status.SUCCEEDED, 10L, 1500);
    }

    /** The newest try of the item, now followed by a press for another one. */
    public FilmTake wished(FilmTake.Kind kind, UUID item) {
        FilmTake newest = FilmSituation.newest(content(), new FilmSituation.Item(kind, item)).orElseThrow();
        return with(newest, newest.madeWith(), true, null);
    }

    /** The next clip of the scene, made from what the driver would take it with. */
    public FilmTake shotAgain(Film.Scene scene) {
        FilmTake.With with = FilmSituation.toMake(content(), new FilmSituation.Item(FilmTake.Kind.CLIP, scene.id()));
        now = now.plusSeconds(60);
        return with(take(FilmTake.Kind.CLIP, scene.id(), next(FilmTake.Kind.CLIP, scene.id()),
                FilmTake.Status.SUCCEEDED, 10L, null), with, false, null);
    }

    /** What a press for a change tried on the picture of a scene asks for. */
    public static FilmTake.With tried(String change) {
        return new FilmTake.With(null, null, change, null, null, true);
    }

    /** The next try of the scene's picture with this change, made from what the driver would take it with. */
    public FilmTake preview(Film.Scene scene, String change) {
        FilmSituation.Item picture = new FilmSituation.Item(FilmTake.Kind.PICTURE, scene.id());
        FilmTake newest = FilmSituation.newest(content(), picture).orElseThrow();
        FilmTake wished = with(newest, newest.madeWith(), true, tried(change));
        FilmTake.With with = FilmSituation.toMake(content(), picture);
        with(wished, newest.madeWith(), false, null);
        now = now.plusSeconds(60);
        return with(take(FilmTake.Kind.PICTURE, scene.id(), next(FilmTake.Kind.PICTURE, scene.id()),
                FilmTake.Status.SUCCEEDED, 40L, null), with, false, null);
    }

    /** The owner puts this take in use, as the store records it. */
    public void choose(FilmTake chosen) {
        FilmTake newest = FilmSituation.newest(content(), new FilmSituation.Item(chosen.kind(), chosen.itemId()))
                .orElseThrow();
        int over = newest.tryNumber() + (newest.again() ? 1 : 0);
        takes.replaceAll(take -> take.kind() != chosen.kind() || !take.itemId().equals(chosen.itemId()) ? take
                : new FilmTake(take.id(), take.kind(), take.itemId(), take.tryNumber(), take.status(), take.runId(),
                        take.failureCode(), take.failureMessage(), take.output(), take.durationMs(), take.credits(),
                        take.createdAt(), take.finishedAt(), take.again(), take.madeWith(), take.asked(),
                        take.id().equals(chosen.id()) ? over : null));
    }
}
