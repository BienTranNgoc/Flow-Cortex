package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.LineHearing;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.film.domain.RepairDirection;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneTakes;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Computes the view of a film from its rows, its two prices and links to its files. */
@Component
public class FilmViews {

    private static final Logger LOG = LoggerFactory.getLogger(FilmViews.class);
    /** A link is handed out again while it has at least this long to live, so a page does not reload its files. */
    private static final Duration STILL_GOOD = Duration.ofMinutes(5);
    private static final int KEPT_LINKS = 5000;
    private static final String OWN_MUSIC = "own";
    /** The clip of a card: there is none to make. */
    private static final FilmView.Item NO_CLIP = new FilmView.Item(FilmSituation.ItemState.DONE, null, null, null,
            null, 0, null, false, null);
    private static final String MUSIC_FILE_NAME = "music";

    private final AssetFiles files;
    private final FilmPrices prices;
    private final SystemRuns runs;
    private final FilmProperties properties;
    private final FilmMusic music;
    private final MediaJobs media;
    private final String mediaBucket;
    private final Clock clock;
    /** Keyed by the day too: after midnight yesterday's link still lives, but every server must give today's. */
    private final Map<List<String>, AssetFileLink> links = new ConcurrentHashMap<>();

    FilmViews(AssetFiles files, FilmPrices prices, SystemRuns runs, FilmProperties properties, FilmMusic music,
            MediaJobs media, @Value("${flowcortex.media.s3.bucket}") String mediaBucket, Clock clock) {
        this.files = files;
        this.prices = prices;
        this.runs = runs;
        this.properties = properties;
        this.music = music;
        this.media = media;
        this.mediaBucket = mediaBucket;
        this.clock = clock;
    }

    /** Where the film stands at the prices of now; {@code fresh} reads the rates again, for a press. */
    FilmSituation situation(Film.Content content, boolean fresh) {
        boolean written = content.film().scriptState() == Film.ScriptState.WRITTEN;
        return FilmSituation.of(content, written ? prices.remaining(content, false, fresh) : null,
                written ? prices.remaining(content, true, fresh) : null,
                FilmSituation.finished(content) ? prices.rebuild(content, fresh) : null);
    }

    /** What shooting one scene again costs, read from the rates again, for a press. */
    Long clipPrice(Film film) {
        return prices.clip(film, true);
    }

    /** What making one item again costs, read from the rates again, for a press. */
    Long itemPrice(Film.Content content, Item item) {
        return prices.one(content, item, true);
    }

    public FilmView of(Film.Content content) {
        Film film = content.film();
        boolean written = film.scriptState() == Film.ScriptState.WRITTEN;
        FilmPrices.ShootPrice shoot = written ? prices.shoot(content, false) : new FilmPrices.ShootPrice(null, null);
        Long board = written ? prices.remaining(content, false, false) : null;
        Long rebuild = FilmSituation.finished(content) ? prices.rebuild(content, false) : null;
        FilmSituation now = FilmSituation.of(content, board, shoot.total(), rebuild);
        List<FilmView.Entry> characters = content.characters().stream()
                .map(it -> entry(content, FilmTake.Kind.CHARACTER, it.id(), it.name(), now))
                .toList();
        List<FilmView.Entry> places = content.places().stream()
                .map(it -> entry(content, FilmTake.Kind.PLACE, it.id(), it.name(), now))
                .toList();
        Long clipPrice = film.shootStartedAt() != null ? prices.clip(film, false) : null;
        Map<UUID, Instant> heard = heard(content);
        List<FilmView.Scene> scenes = content.scenes().stream()
                .map(scene -> scene(content, scene, now, clipPrice, heard))
                .toList();
        int clipsDone = clipsDone(content);
        List<Item> storyboard = FilmSituation.storyboardItems(content);
        int made = (int) storyboard.stream()
                .filter(it -> FilmSituation.state(content, it) == FilmSituation.ItemState.DONE).count();
        String failure = failure(content, now, shoot.total());
        return new FilmView(film.id(), film.title(), now.status(), failure, film.style(), film.frame(),
                film.leftOut(), content.scenes().stream().mapToInt(Film.Scene::seconds).sum(), characters, places,
                scenes, new FilmView.Progress(made, storyboard.size(), clipsDone, content.castScenes().size()),
                now.storyboardPrice(), now.shootPrice(), shoot.clips(), shoot.finish(), film.ceilingCredits(),
                FilmSituation.spent(content, false) + FilmSituation.spent(content, true),
                now.offers().stream().map(offer -> new FilmView.Offer(offer.action(), offer.credits())).toList(),
                finished(content),
                now.working() && film.turnSince() != null
                        && content.takes().stream().noneMatch(FilmSituation::open),
                properties.voices().stream().map(voice -> new FilmView.Voice(voice.id(), voice.gender())).toList(),
                music(film), musicUrl(film), rebuild(content, now, rebuild),
                SceneTakes.choosable(content, now.shootPrice()), SceneCheck.toCheck(content, clock.instant()).size());
    }

    /** The scenes that have a clip, also while another one is made. */
    static int clipsDone(Film.Content content) {
        return (int) content.scenes().stream()
                .filter(scene -> !SceneTakes.made(content, scene.id()).isEmpty()).count();
    }

    /** What is told of a finished film that no longer matches its lines and clips, or {@code null} when it does. */
    private static FilmView.Rebuild rebuild(Film.Content content, FilmSituation now, Long credits) {
        List<Item> steps = FilmSituation.finished(content) ? FilmSituation.toBuild(content) : List.<Item>of();
        if (steps.isEmpty()) {
            return null;
        }
        // Why the last one stopped, until the next one is under way.
        String failure = now.status() == FilmSituation.Status.FINISHING ? null : steps.stream()
                .flatMap(step -> FilmSituation.newest(content, step).stream())
                .filter(take -> take.status() == FilmTake.Status.FAILED)
                .max(Comparator.comparing(FilmTake::createdAt))
                .map(FilmTake::failureCode).orElse(null);
        return new FilmView.Rebuild(credits, FilmSituation.finishingTries(content), failure);
    }

    private String music(Film film) {
        return film.ownMusicToPlay() != null ? OWN_MUSIC
                : music.find(film.trackToPlay()).map(FilmMusic.Track::mood).orElse(null);
    }

    /** The address that plays the film's music. Music that cannot be had is left out; the film is read all the same. */
    private String musicUrl(Film film) {
        try {
            if (film.ownMusicToPlay() != null) {
                return media.filmPicture(film.ownerId(), film.ownMusicToPlay())
                        .map(own -> musicLink(own.input().bucket(), own.input().objectKey())).orElse(null);
            }
            return music.find(film.trackToPlay()).map(track -> musicLink(mediaBucket, track.key())).orElse(null);
        } catch (RuntimeException e) {
            LOG.warn("Music of a film gets no link: film={}", film.id(), e);
            return null;
        }
    }

    private String musicLink(String bucket, String objectKey) {
        return link(new FilmTake.Output(bucket, objectKey, null), Disposition.INLINE, MUSIC_FILE_NAME);
    }

    /** When the engine last heard from the runs of the clips under way. */
    private Map<UUID, Instant> heard(Film.Content content) {
        List<UUID> open = content.takes().stream()
                .filter(take -> take.kind() == FilmTake.Kind.CLIP && FilmSituation.open(take))
                .map(FilmTake::runId)
                .filter(Objects::nonNull)
                .toList();
        return open.isEmpty() ? Map.of() : runs.lastHeard(content.film().ownerId(), open);
    }

    /**
     * Why the film stands: its script's code, else, once it rests, the newest failed item's, else, for a shoot that
     * stopped with nothing failed, that what is left now costs more than was agreed. An unknown price is not a changed
     * one. While the film is at work only its items say why they failed.
     */
    private static String failure(Film.Content content, FilmSituation now, Long shootPrice) {
        if (content.film().failureCode() != null) {
            return content.film().failureCode();
        }
        if (now.working()) {
            return null;
        }
        String failed = content.takes().stream()
                .filter(take -> take.status() == FilmTake.Status.FAILED)
                .filter(take -> FilmSituation.state(content, new Item(take.kind(), take.itemId()))
                        == FilmSituation.ItemState.FAILED)
                .reduce((older, newer) -> newer)
                .map(FilmTake::failureCode).orElse(null);
        // An agreed total of nothing is one the deletion took back, not one the price rose above.
        boolean risen = content.film().shootStartedAt() != null && shootPrice != null
                && !Long.valueOf(0).equals(content.film().shootAgreedCredits())
                && now.offer(FilmSituation.Action.RESUME).isPresent()
                && !FilmSituation.covered(content, true, shootPrice);
        return failed == null && risen ? "price_changed" : failed;
    }

    private FilmView.Entry entry(Film.Content content, FilmTake.Kind kind, UUID id, String name, FilmSituation now) {
        Item subject = new Item(kind, id);
        return new FilmView.Entry(id, name, redoable(content, item(content, kind, id, name), subject, now),
                SceneTakes.previewable(content, now.storyboardPrice()) ? lookPrice(content, subject) : null);
    }

    /**
     * What another look of a character or place of a finished film costs: its picture, then a preview for each cast
     * scene that shows it. {@code null} while one of them, or a clip of such a scene, is being made, for a place that
     * only cards show, or without a price.
     */
    private Long lookPrice(Film.Content content, Item subject) {
        List<Item> pictures = SceneTakes.lookPictures(content, subject);
        if (!SceneTakes.lookable(content, subject) || FilmSituation.changing(content, subject)
                || pictures.stream().anyMatch(picture -> SceneTakes.changing(content, picture.id()))) {
            return null;
        }
        Long total = prices.one(content, subject, false);
        for (Item picture : pictures) {
            Long one = total == null ? null : prices.one(content, picture, false);
            total = one == null ? null : total + one;
        }
        return total;
    }

    private FilmView.Scene scene(Film.Content content, Film.Scene scene, FilmSituation now, Long clipPrice,
            Map<UUID, Instant> heard) {
        List<Film.Line> spoken = content.lines().stream().filter(line -> line.sceneId().equals(scene.id())).toList();
        List<Integer> sounds = spoken.stream()
                .map(line -> FilmSituation.result(content, new Item(FilmTake.Kind.LINE, line.id()))
                        .map(FilmTake::durationMs).orElse(null))
                .filter(Objects::nonNull)
                .toList();
        List<FilmView.Line> lines = spoken.stream()
                .map(line -> {
                    Item sound = new Item(FilmTake.Kind.LINE, line.id());
                    FilmTake.With with = FilmSituation.with(content, sound);
                    return new FilmView.Line(line.id(), line.speakerId(), with.voice(), with.words(),
                            redoable(content, item(content, sound.kind(), line.id(), "line-" + line.position()),
                                    sound, now),
                            FilmSituation.result(content, sound).map(FilmTake::durationMs).orElse(null),
                            LineHearing.check(content, line, properties.hearLines(), clock.instant()));
                })
                .toList();
        String name = "scene-" + scene.position();
        Item picture = new Item(FilmTake.Kind.PICTURE, scene.id());
        boolean changeable = !scene.card() && SceneTakes.previewable(content, now.storyboardPrice())
                && !SceneTakes.changing(content, scene.id()) && !FilmSituation.mixed(content, picture);
        FilmView.Item clip = scene.card() ? NO_CLIP
                : clip(content, scene.id(), name, now.shootPrice(), clipPrice, heard);
        return new FilmView.Scene(scene.id(), scene.position(), scene.seconds(), scene.summary(), scene.timeOfDay(),
                scene.placeId(), scene.characterIds(), picture(content, scene, name, now), clip,
                takes(content, scene.id(), name, clip.retryCredits() != null),
                preview(content, scene.id(), name), changeable ? prices.one(content, picture, false) : null,
                !scene.card() && FilmSituation.finished(content)
                        ? SceneTakes.unseen(content, scene.id()).stream().map(FilmTake::itemId).toList() : List.of(),
                lines, sounds.size() == spoken.size() ? LineTrack.fit(scene.seconds(), sounds) : null,
                scene.cardText(), FilmSituation.cardTextOpen(content, scene));
    }

    /** The scene's picture; once the scene has a clip, that of its clip in use, which no preview changes. */
    private FilmView.Item picture(Film.Content content, Film.Scene scene, String name, FilmSituation now) {
        Item item = new Item(FilmTake.Kind.PICTURE, scene.id());
        FilmTake shown = SceneTakes.shown(content, scene.id()).orElse(null);
        if (shown == null || SceneTakes.made(content, scene.id()).isEmpty()) {
            return redoable(content, item(content, FilmTake.Kind.PICTURE, scene.id(), name), item, now);
        }
        FilmTake newest = FilmSituation.newest(content, item).orElseThrow();
        FilmTake.With with = shown.madeWith();
        return new FilmView.Item(FilmSituation.ItemState.DONE, shown(shown, name),
                newest.preview() ? null : newest.failureCode(), null, null, newest.tryNumber(),
                with == null ? null : with.note(), false, with == null ? null : with.all());
    }

    /** The address of the picture a scene is shown with, or {@code null} when it has none. */
    String scenePicture(Film.Content content, Film.Scene scene) {
        return SceneTakes.shown(content, scene.id()).map(take -> shown(take, "scene-" + scene.position()))
                .orElse(null);
    }

    /** The address of the picture of a character or place as a finished film plays it, or {@code null}. */
    String playedPicture(Film.Content content, Item subject, String name) {
        return SceneTakes.played(content, subject).map(take -> shown(take, name)).orElse(null);
    }

    private FilmView.Preview preview(Film.Content content, UUID sceneId, String name) {
        FilmTake newest = FilmSituation.newest(content, new Item(FilmTake.Kind.PICTURE, sceneId)).orElse(null);
        FilmTake made = SceneTakes.preview(content, sceneId).orElse(null);
        boolean drawing = SceneTakes.drawing(content, sceneId);
        boolean failed = !drawing && newest != null && newest.preview()
                && newest.status() == FilmTake.Status.FAILED
                // Told until the scene has a clip made later.
                && SceneTakes.made(content, sceneId).stream()
                        .noneMatch(clip -> clip.createdAt().isAfter(newest.createdAt()));
        if (made == null && !drawing && !failed) {
            return null;
        }
        FilmSituation.ItemState state;
        FilmTake.With with;
        if (drawing) {
            state = newest.again() ? FilmSituation.ItemState.PENDING : FilmSituation.ItemState.RUNNING;
            with = newest.again() ? newest.asked() : newest.madeWith();
        } else {
            state = made != null ? FilmSituation.ItemState.DONE : FilmSituation.ItemState.FAILED;
            with = made != null ? made.madeWith() : newest.madeWith();
        }
        return new FilmView.Preview(made == null ? null : made.id(), new FilmView.Item(state,
                made == null ? null : shown(made, name + "-preview"), failed ? newest.failureCode() : null, null,
                null, newest.tryNumber(), with.note(), false, null), failed ? newest.madeWith().note() : null);
    }

    /** {@code reshootable} is whether a press for another clip of the scene is offered. */
    private List<FilmView.Take> takes(Film.Content content, UUID sceneId, String name, boolean reshootable) {
        List<FilmTake> made = SceneTakes.made(content, sceneId);
        UUID used = FilmSituation.result(content, new Item(FilmTake.Kind.CLIP, sceneId)).map(FilmTake::id).orElse(null);
        return IntStream.range(0, made.size())
                .mapToObj(i -> {
                    FilmTake take = made.get(i);
                    Optional<FilmTake> opened = SceneTakes.openedOn(content, take);
                    return new FilmView.Take(take.id(), i + 1, shown(take, name),
                            take.madeWith() == null ? null : take.madeWith().note(), take.id().equals(used),
                            opened.map(picture -> shown(picture, name)).orElse(null),
                            opened.filter(FilmTake::preview).map(picture -> picture.madeWith().note()).orElse(null),
                            check(content, take, reshootable && take.id().equals(used)));
                })
                .toList();
    }

    private FilmView.Check check(Film.Content content, FilmTake clip, boolean reshootable) {
        return SceneCheck.of(content, clip).map(check -> {
            SceneCheck.State state = check.state(clock.instant());
            List<SceneCheck.Finding> findings = state == SceneCheck.State.PROBLEM ? check.findings() : List.of();
            return new FilmView.Check(state, findings,
                    reshootable ? RepairDirection.of(content, clip, findings) : null);
        }).orElse(null);
    }

    /** The item with the price of making it again, when that is offered. */
    private FilmView.Item redoable(Film.Content content, FilmView.Item view, Item item, FilmSituation now) {
        if (!FilmSituation.redoable(content, item, now.storyboardPrice(), now.shootPrice())) {
            return view;
        }
        return new FilmView.Item(view.state(), view.url(), view.failureCode(), prices.one(content, item, false),
                view.heardAt(), view.tries(), view.note(), view.behind(),
                view.allScenes());
    }

    private FilmView.Item item(Film.Content content, FilmTake.Kind kind, UUID id, String name) {
        Item item = new Item(kind, id);
        FilmSituation.ItemState state = FilmSituation.state(content, item);
        String url = shown(content, item, name);
        Optional<FilmTake> newest = FilmSituation.newest(content, item);
        // Also on an item that is done: a later try failed, and the earlier result stays in use.
        String failure = state == FilmSituation.ItemState.FAILED || state == FilmSituation.ItemState.DONE
                ? newest.filter(take -> take.status() == FilmTake.Status.FAILED)
                        .map(FilmTake::failureCode).orElse(null)
                : null;
        FilmTake.With with = FilmSituation.with(content, item);
        return new FilmView.Item(state, url, failure, null, null,
                newest.map(FilmTake::tryNumber).orElse(0), with.note(), FilmSituation.behind(content, item), with.all());
    }

    private FilmView.Item clip(Film.Content content, UUID sceneId, String name, Long shootPrice, Long clipPrice,
            Map<UUID, Instant> heard) {
        FilmView.Item clip = item(content, FilmTake.Kind.CLIP, sceneId, name);
        FilmTake newest = FilmSituation.newest(content, new Item(FilmTake.Kind.CLIP, sceneId)).orElse(null);
        if (newest == null) {
            return clip;
        }
        Instant heardAt = null;
        if (FilmSituation.open(newest)) {
            heardAt = newest.runId() == null ? null : heard.get(newest.runId());
        } else if ("lease_expired".equals(clip.failureCode())) {
            heardAt = newest.finishedAt();
        }
        boolean offered = SceneTakes.begun(content)
                ? SceneTakes.open(content, shootPrice) && !SceneTakes.changing(content, sceneId)
                : FilmSituation.reshootable(content, sceneId, shootPrice);
        return new FilmView.Item(clip.state(), clip.url(), clip.failureCode(), offered ? clipPrice : null, heardAt,
                clip.tries(),
                clip.note(), false, null);
    }

    private FilmView.Finished finished(Film.Content content) {
        return FilmSituation.result(content, new Item(FilmTake.Kind.CUT, content.film().id()))
                .map(take -> {
                    String name = content.film().title() + ".mp4";
                    String play = link(take.output(), Disposition.INLINE, name);
                    return play == null ? null
                            : new FilmView.Finished(play, link(take.output(), Disposition.ATTACHMENT, name),
                                    take.durationMs());
                })
                .orElse(null);
    }

    /** The address that shows the item's result, or {@code null} when it has none. */
    String shown(Film.Content content, Item item, String name) {
        return FilmSituation.result(content, item).map(take -> shown(take, name)).orElse(null);
    }

    private String shown(FilmTake take, String name) {
        return link(take.output(), Disposition.INLINE, name + extension(take.output()));
    }

    /** A signed link to a stored file, or {@code null} when none can be made. */
    private String link(FilmTake.Output output, Disposition disposition, String name) {
        if (!files.serves(output.bucket())) {
            return null;
        }
        Instant now = clock.instant();
        List<String> key = List.of(output.objectKey(), disposition.name(), name,
                LocalDate.ofInstant(now, AssetFiles.DAY_ZONE).toString());
        AssetFileLink link = links.get(key);
        if (link == null || link.expiresAt().minus(STILL_GOOD).isBefore(now)) {
            link = files.signForDay(output.bucket(), output.objectKey(), disposition, name, output.mime());
            if (links.size() >= KEPT_LINKS) {
                links.clear();
            }
            links.put(key, link);
        }
        return link.url();
    }

    private static String extension(FilmTake.Output output) {
        return output.objectKey().substring(output.objectKey().lastIndexOf('.'));
    }
}
