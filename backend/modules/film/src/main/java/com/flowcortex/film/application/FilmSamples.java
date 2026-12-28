package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Films administrators mark for every signed-in member to watch. A sample is a finished film of an ordinary account
 * with a mark; its view is a type of its own, with no price, note, offer, download address or owner. Nothing here
 * writes to a film but the mark.
 */
@Service
public class FilmSamples {

    static final int READ = 12;
    static final Duration KEPT = Duration.ofMinutes(2);

    @Schema(name = "FilmSampleCard")
    public record Card(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String style,
            @Schema(requiredMode = RequiredMode.REQUIRED) int seconds,
            String pictureUrl) {
    }

    /** A character or a place with its picture. */
    @Schema(name = "FilmSampleEntry")
    public record Entry(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            String pictureUrl) {
    }

    /** {@code speaker} is {@code null} for the narrator. */
    @Schema(name = "FilmSampleLine")
    public record Line(
            String speaker,
            @Schema(requiredMode = RequiredMode.REQUIRED) String words) {
    }

    @Schema(name = "FilmSampleScene")
    public record Scene(
            @Schema(requiredMode = RequiredMode.REQUIRED) int position,
            @Schema(requiredMode = RequiredMode.REQUIRED) int seconds,
            @Schema(requiredMode = RequiredMode.REQUIRED) String summary,
            String pictureUrl,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Line> lines) {
    }

    @Schema(name = "FilmSampleVideo")
    public record Video(
            @Schema(requiredMode = RequiredMode.REQUIRED) String playUrl,
            Integer durationMs) {
    }

    @Schema(name = "FilmSample")
    public record Sample(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) String story,
            @Schema(requiredMode = RequiredMode.REQUIRED) String style,
            @Schema(requiredMode = RequiredMode.REQUIRED) String frame,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Entry> characters,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Entry> places,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Scene> scenes,
            Video film) {
    }

    private record Listed(List<Card> cards, Instant at) {
    }

    private final FilmService films;
    private final FilmStore store;
    private final FilmViews views;
    private final Clock clock;
    private volatile Listed listed;

    FilmSamples(FilmService films, FilmStore store, FilmViews views, Clock clock) {
        this.films = films;
        this.store = store;
        this.views = views;
        this.clock = clock;
    }

    /** The samples to show, the longest marked first; read once in two minutes. A read that fails is not kept. */
    public List<Card> list() {
        films.requireEnabled();
        Instant now = clock.instant();
        Listed known = listed;
        if (known != null && known.at().plus(KEPT).isAfter(now)) {
            return known.cards();
        }
        List<Card> cards = store.readSamples(READ).stream()
                .filter(sample -> finished(sample.content()))
                .map(this::card)
                .toList();
        listed = new Listed(cards, now);
        return cards;
    }

    /** One sample as its maker sees it; not found when unmarked, trashed or not finished. */
    public Sample get(UUID filmId) {
        films.requireEnabled();
        FilmStore.Sample sample = store.readSample(filmId)
                .filter(found -> finished(found.content()))
                .orElseThrow(FilmService::notFound);
        return view(sample);
    }

    /**
     * Marks a finished film as a sample, under the title it has now: a later rename by its owner does not change what
     * every member reads. The film row is locked, so no try or deletion slips between the check and the mark.
     */
    @Transactional
    public void mark(UUID adminId, UUID filmId) {
        films.requireEnabled();
        if (!store.lockLive(filmId)) {
            throw FilmService.notFound();
        }
        Film.Content content = store.read(filmId).orElseThrow(FilmService::notFound);
        if (!finished(content)) {
            throw new UnprocessableEntityException(new LocalizedMessage("film.sample.notFinished"),
                    "FILM_NOT_FINISHED");
        }
        // Every member sees and hears a sample, and nobody asked the owner whether their files may be shown.
        if (!store.references(filmId).isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("film.sample.ownPictures"),
                    "FILM_SAMPLE_OWN_PICTURES");
        }
        if (content.film().ownMusic() != null) {
            throw new UnprocessableEntityException(new LocalizedMessage("film.sample.ownMusic"),
                    "FILM_SAMPLE_OWN_MUSIC");
        }
        store.markSample(filmId, adminId, content.film().title(), clock.instant());
    }

    public void unmark(UUID filmId) {
        films.requireEnabled();
        if (!store.unmarkSample(filmId)) {
            throw FilmService.notFound();
        }
    }

    /** At rest with every part made and the whole film there; no price is needed to tell. */
    private static boolean finished(Film.Content content) {
        return content.film().scriptState() == Film.ScriptState.WRITTEN
                && FilmSituation.of(content, null, null).status() == FilmSituation.Status.DONE;
    }

    private Card card(FilmStore.Sample sample) {
        Film.Content content = sample.content();
        String picture = content.scenes().isEmpty() ? null : scenePicture(content, content.scenes().getFirst());
        return new Card(content.film().id(), sample.name(), content.film().style(),
                content.scenes().stream().mapToInt(Film.Scene::seconds).sum(), picture);
    }

    private Sample view(FilmStore.Sample sample) {
        Film.Content content = sample.content();
        Film film = content.film();
        Map<UUID, String> speakers = content.characters().stream()
                .collect(Collectors.toMap(Film.Cast::id, Film.Cast::name));
        Function<Film.Line, Line> line = it -> new Line(speakers.get(it.speakerId()),
                FilmSituation.with(content, new Item(FilmTake.Kind.LINE, it.id())).words());
        return new Sample(film.id(), sample.name(), film.input().story(), film.style(), film.frame(),
                content.characters().stream()
                        .map(it -> new Entry(it.id(), it.name(), views.shown(content,
                                new Item(FilmTake.Kind.CHARACTER, it.id()), it.name())))
                        .toList(),
                content.places().stream()
                        .map(it -> new Entry(it.id(), it.name(), views.shown(content,
                                new Item(FilmTake.Kind.PLACE, it.id()), it.name())))
                        .toList(),
                content.scenes().stream()
                        .map(scene -> new Scene(scene.position(), scene.seconds(), scene.summary(),
                                scenePicture(content, scene),
                                content.lines().stream()
                                        .filter(it -> it.sceneId().equals(scene.id()))
                                        .map(line)
                                        .toList()))
                        .toList(),
                video(content, sample.name()));
    }

    private String scenePicture(Film.Content content, Film.Scene scene) {
        return views.shown(content, new Item(FilmTake.Kind.PICTURE, scene.id()), "scene-" + scene.position());
    }

    private Video video(Film.Content content, String name) {
        Item cut = new Item(FilmTake.Kind.CUT, content.film().id());
        String play = views.shown(content, cut, name);
        return play == null ? null
                : new Video(play, FilmSituation.result(content, cut).map(FilmTake::durationMs).orElse(null));
    }
}
