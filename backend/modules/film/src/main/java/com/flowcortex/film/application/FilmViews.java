package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.AssetFiles.Disposition;
import com.flowcortex.media.api.AssetFileLink;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Computes the view of a film from its rows, its two prices and links to its files. */
@Component
public class FilmViews {

    /** A link is handed out again while it has at least this long to live, so a page does not reload its files. */
    private static final Duration STILL_GOOD = Duration.ofMinutes(5);
    private static final int KEPT_LINKS = 5000;

    private final AssetFiles files;
    private final FilmPrices prices;
    private final Clock clock;
    // shortcut: per server, and only as long as the project's signed links live; a stable address needs a route.
    private final Map<List<String>, AssetFileLink> links = new ConcurrentHashMap<>();

    FilmViews(AssetFiles files, FilmPrices prices, Clock clock) {
        this.files = files;
        this.prices = prices;
        this.clock = clock;
    }

    /** Where the film stands at the prices of now; {@code fresh} reads the rates again, for a press. */
    FilmSituation situation(Film.Content content, boolean fresh) {
        boolean written = content.film().scriptState() == Film.ScriptState.WRITTEN;
        return FilmSituation.of(content, written ? prices.remaining(content, false, fresh) : null,
                written ? prices.remaining(content, true, fresh) : null);
    }

    public FilmView of(Film.Content content) {
        Film film = content.film();
        boolean written = film.scriptState() == Film.ScriptState.WRITTEN;
        FilmPrices.ShootPrice shoot = written ? prices.shoot(content, false) : new FilmPrices.ShootPrice(null, null);
        FilmSituation now = FilmSituation.of(content, written ? prices.remaining(content, false, false) : null,
                shoot.total());
        List<FilmView.Entry> characters = content.characters().stream()
                .map(it -> new FilmView.Entry(it.id(), it.name(),
                        item(content, FilmTake.Kind.CHARACTER, it.id(), it.name())))
                .toList();
        List<FilmView.Entry> places = content.places().stream()
                .map(it -> new FilmView.Entry(it.id(), it.name(),
                        item(content, FilmTake.Kind.PLACE, it.id(), it.name())))
                .toList();
        List<FilmView.Scene> scenes = content.scenes().stream().map(scene -> scene(content, scene)).toList();
        int clipsDone = (int) scenes.stream()
                .filter(scene -> scene.clip().state() == FilmSituation.ItemState.DONE).count();
        List<Item> storyboard = FilmSituation.storyboardItems(content);
        int made = (int) storyboard.stream()
                .filter(it -> FilmSituation.state(content, it) == FilmSituation.ItemState.DONE).count();
        String failure = failure(content, now, shoot.total());
        return new FilmView(film.id(), film.title(), now.status(), failure, film.style(), film.frame(),
                film.leftOut(), content.scenes().stream().mapToInt(Film.Scene::seconds).sum(), characters, places,
                scenes, new FilmView.Progress(made, storyboard.size(), clipsDone, scenes.size()),
                now.storyboardPrice(), now.shootPrice(), shoot.clips(), shoot.finish(), film.ceilingCredits(),
                FilmSituation.spent(content, false) + FilmSituation.spent(content, true),
                now.offers().stream().map(offer -> new FilmView.Offer(offer.action(), offer.credits())).toList(),
                now.status() == FilmSituation.Status.DONE ? finished(content) : null);
    }

    /**
     * Why the film stands: its script's code, else the newest failed item's, else, for a shoot that stopped with
     * nothing failed, that what is left now costs more than was agreed. An unknown price is not a changed one.
     */
    private static String failure(Film.Content content, FilmSituation now, Long shootPrice) {
        if (content.film().failureCode() != null) {
            return content.film().failureCode();
        }
        String failed = content.takes().stream()
                .filter(take -> take.status() == FilmTake.Status.FAILED)
                .filter(take -> FilmSituation.state(content, new Item(take.kind(), take.itemId()))
                        == FilmSituation.ItemState.FAILED)
                .reduce((older, newer) -> newer)
                .map(FilmTake::failureCode).orElse(null);
        boolean risen = content.film().shootStartedAt() != null && shootPrice != null
                && now.offer(FilmSituation.Action.RESUME).isPresent()
                && !FilmSituation.covered(content, true, shootPrice);
        return failed == null && risen ? "price_changed" : failed;
    }

    private FilmView.Scene scene(Film.Content content, Film.Scene scene) {
        List<Film.Line> spoken = content.lines().stream().filter(line -> line.sceneId().equals(scene.id())).toList();
        List<Integer> sounds = spoken.stream()
                .map(line -> FilmSituation.result(content, new Item(FilmTake.Kind.LINE, line.id()))
                        .map(FilmTake::durationMs).orElse(null))
                .filter(Objects::nonNull)
                .toList();
        List<FilmView.Line> lines = spoken.stream()
                .map(line -> new FilmView.Line(line.id(), line.speakerId(), voice(content, line), line.words(),
                        item(content, FilmTake.Kind.LINE, line.id(), "line-" + line.position()),
                        FilmSituation.result(content, new Item(FilmTake.Kind.LINE, line.id()))
                                .map(FilmTake::durationMs).orElse(null)))
                .toList();
        String name = "scene-" + scene.position();
        return new FilmView.Scene(scene.id(), scene.position(), scene.seconds(), scene.summary(), scene.timeOfDay(),
                scene.placeId(), scene.characterIds(), item(content, FilmTake.Kind.PICTURE, scene.id(), name),
                item(content, FilmTake.Kind.CLIP, scene.id(), name), lines,
                sounds.size() == spoken.size() ? LineTrack.fit(scene.seconds(), sounds) : null);
    }

    private static String voice(Film.Content content, Film.Line line) {
        return content.characters().stream()
                .filter(character -> character.id().equals(line.speakerId()))
                .map(Film.Cast::voice)
                .findFirst().orElse(content.film().narratorVoice());
    }

    private FilmView.Item item(Film.Content content, FilmTake.Kind kind, UUID id, String name) {
        Item item = new Item(kind, id);
        FilmSituation.ItemState state = FilmSituation.state(content, item);
        String url = FilmSituation.result(content, item)
                .map(take -> link(take.output(), Disposition.INLINE, name + extension(take.output())))
                .orElse(null);
        String failure = state == FilmSituation.ItemState.FAILED
                ? FilmSituation.newest(content, item).map(FilmTake::failureCode).orElse(null) : null;
        return new FilmView.Item(state, url, failure);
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

    /** A signed link to a stored file, or {@code null} when none can be made. */
    private String link(FilmTake.Output output, Disposition disposition, String name) {
        if (!files.serves(output.bucket())) {
            return null;
        }
        List<String> key = List.of(output.objectKey(), disposition.name(), name);
        Instant now = clock.instant();
        AssetFileLink link = links.get(key);
        if (link == null || link.expiresAt().minus(STILL_GOOD).isBefore(now)) {
            link = files.sign(output.bucket(), output.objectKey(), disposition, name, output.mime());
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
