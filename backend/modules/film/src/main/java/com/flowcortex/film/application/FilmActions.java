package com.flowcortex.film.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Action;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.SystemRuns;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The presses on a film. Each is checked against what {@link FilmSituation} offers, records the price agreed to and
 * answers at once; the work itself goes on behind it. A repeated press on a film already at work changes nothing.
 */
@Service
public class FilmActions {

    static final int MAX_FILM_SECONDS = 170;

    private final FilmService films;
    private final FilmStore store;
    private final FilmViews views;
    private final SystemRuns runs;
    private final CreditAccounts credits;
    private final FilmRunner runner;
    private final FilmScripts scripts;
    private final Clock clock;

    FilmActions(FilmService films, FilmStore store, FilmViews views, SystemRuns runs, CreditAccounts credits,
            FilmRunner runner, FilmScripts scripts, Clock clock) {
        this.films = films;
        this.store = store;
        this.views = views;
        this.runs = runs;
        this.credits = credits;
        this.runner = runner;
        this.scripts = scripts;
        this.clock = clock;
    }

    /** Agrees to the price of the storyboard, for a film that waits for it. */
    public void storyboard(UUID ownerId, UUID filmId, Long agreedCredits) {
        Film.Content content = films.get(ownerId, filmId);
        FilmSituation now = views.situation(content, true);
        FilmSituation.Offer offer = now.offer(Action.STORYBOARD).orElse(null);
        if (offer == null) {
            if (now.status() == FilmSituation.Status.DRAFTING) {
                return;
            }
            throw notOffered();
        }
        long price = agreed(offer.credits(), agreedCredits);
        requireBalance(ownerId, price);
        store.agree(filmId, false, FilmSituation.spent(content, false) + price, clock.instant());
        runner.advance(filmId);
    }

    /** Starts the shoot: offered, length, price, balance, clip region, then the one mark. */
    public void shoot(UUID ownerId, UUID filmId, Long agreedCredits) {
        Film.Content content = films.get(ownerId, filmId);
        FilmSituation now = views.situation(content, true);
        if (content.film().shootStartedAt() != null) {
            if (now.working()) {
                return;
            }
            throw notOffered();
        }
        FilmSituation.Offer offer = now.offer(Action.SHOOT)
                .orElseThrow(() -> new ConflictException(new LocalizedMessage("film.notReady"), "FILM_NOT_READY"));
        if (content.scenes().stream().mapToInt(Film.Scene::seconds).sum() > MAX_FILM_SECONDS) {
            throw new ConflictException(new LocalizedMessage("film.tooLong"), "FILM_TOO_LONG");
        }
        long price;
        try {
            price = agreed(offer.credits(), agreedCredits);
            requireBalance(ownerId, price);
        } catch (FilmPriceChangedException | InsufficientCreditsException refused) {
            // Another press may have started the shoot, and been charged, since the film was read.
            if (films.get(ownerId, filmId).film().shootStartedAt() != null) {
                return;
            }
            throw refused;
        }
        runs.requireClipRegion();
        // False when another press marked it first: that press's shoot is this one too.
        store.markShootStarted(ownerId, filmId, price, clock.instant());
        runner.advance(filmId);
    }

    /** Makes the failed or missing items again and goes on. */
    public void resume(UUID ownerId, UUID filmId, Long agreedCredits) {
        Film.Content content = films.get(ownerId, filmId);
        FilmSituation now = views.situation(content, true);
        FilmSituation.Offer offer = now.offer(Action.RESUME).orElse(null);
        if (offer == null) {
            if (now.working()) {
                return;
            }
            throw notOffered();
        }
        if (content.film().scriptState() == Film.ScriptState.FAILED) {
            if (scripts.rewrite(ownerId, filmId)) {
                runner.write(filmId);
            }
            return;
        }
        long price = agreed(offer.credits(), agreedCredits);
        requireBalance(ownerId, price);
        boolean shoot = content.film().shootStartedAt() != null;
        // A resume of the finishing run alone leads to no clip.
        if (shoot && FilmSituation.shootItems(content).stream().anyMatch(item -> item.kind() == FilmTake.Kind.CLIP
                && FilmSituation.state(content, item) != FilmSituation.ItemState.DONE)) {
            runs.requireClipRegion();
        }
        long total = FilmSituation.spent(content, shoot) + price;
        List<UUID> failed = Stream.of(FilmSituation.storyboardItems(content), FilmSituation.shootItems(content))
                .flatMap(List::stream)
                .filter(item -> FilmSituation.state(content, item) == FilmSituation.ItemState.FAILED)
                .map(item -> FilmSituation.newest(content, item).orElseThrow().id())
                .toList();
        if (failed.isEmpty()) {
            store.agree(filmId, shoot, total, clock.instant());
        } else {
            store.askAgain(filmId, shoot, total, failed, clock.instant());
        }
        runner.advance(filmId);
    }

    /**
     * Shoots failed scenes again while others go on: offered, price, balance, clip region, then the wish. The agreed
     * total stays, as the failed tries were given back. A scene a first press already took adds nothing.
     */
    public void reshoot(UUID ownerId, UUID filmId, List<UUID> sceneIds, Long agreedCredits) {
        Film.Content content = films.get(ownerId, filmId);
        if (content.film().shootStartedAt() == null || sceneIds == null || sceneIds.isEmpty()) {
            throw notOffered();
        }
        Long shootPrice = views.situation(content, true).shootPrice();
        List<UUID> failed = new ArrayList<>();
        for (UUID sceneId : sceneIds.stream().distinct().toList()) {
            if (content.scenes().stream().noneMatch(scene -> scene.id().equals(sceneId))) {
                throw notOffered();
            }
            Item clip = new Item(FilmTake.Kind.CLIP, sceneId);
            if (FilmSituation.reshootable(content, sceneId, shootPrice)) {
                failed.add(FilmSituation.newest(content, clip).orElseThrow().id());
            } else if (!alreadyTaken(content, clip)) {
                throw notOffered();
            }
        }
        if (failed.isEmpty()) {
            return;
        }
        Long one = views.clipPrice(content.film());
        requireBalance(ownerId, agreed(one == null ? null : one * failed.size(), agreedCredits));
        runs.requireClipRegion();
        store.askAgain(filmId, true, null, failed, clock.instant());
        runner.advance(filmId);
    }

    /** Waiting, under way, or made by a later try; a scene made at its first try was never offered. */
    private static boolean alreadyTaken(Film.Content content, Item clip) {
        return switch (FilmSituation.state(content, clip)) {
            case PENDING, RUNNING -> true;
            case DONE -> FilmSituation.newest(content, clip).orElseThrow().tryNumber() > 1;
            case FAILED -> false;
        };
    }

    private static long agreed(Long price, Long agreedCredits) {
        if (price == null || !Objects.equals(price, agreedCredits)) {
            throw new FilmPriceChangedException(price);
        }
        return price;
    }

    private void requireBalance(UUID ownerId, long price) {
        if (credits.enabled()) {
            long balance = credits.balance(ownerId);
            if (balance < price) {
                throw new InsufficientCreditsException(balance, price);
            }
        }
    }

    private static ConflictException notOffered() {
        return new ConflictException(new LocalizedMessage("film.action.notOffered"), "FILM_ACTION_NOT_OFFERED");
    }
}
