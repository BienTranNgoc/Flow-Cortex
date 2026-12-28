package com.flowcortex.film.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.film.domain.CardText;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.FilmSituation.Action;
import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.ItemState;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.SceneTakes;
import com.flowcortex.film.domain.ScriptCheck;
import com.flowcortex.film.domain.ScriptRules;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.SystemRuns;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The presses on a film. Each is checked against what {@link FilmSituation} offers, records the price agreed to and
 * answers at once; the work itself goes on behind it. A repeated press on a film already at work changes nothing.
 * <p>
 * A press that depends on the storyboard is stored only when the film is still as it was read; otherwise the film is
 * read and the press decided again.
 */
@Service
public class FilmActions {

    static final int MAX_NOTE = ScriptRules.MAX_NOTE;
    private static final int DECISIONS = 5;

    /** What can be made again on its own; a scene's id names its picture as well as its clip. */
    public enum Redone {
        PICTURE, LINE, CHARACTER, PLACE
    }

    /**
     * A scene to shoot again; {@code after} is the number of tries the page shows for its clip. {@code note} is the
     * direction of the new clip: {@code null} keeps that of the clip in use, an empty one removes it. {@code preview}
     * is the scene's present preview to open the clip on; {@code null} opens it on the picture of the clip in use.
     */
    @Schema(name = "FilmRetake")
    public record Retake(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID sceneId,
            @Schema(requiredMode = RequiredMode.REQUIRED) Integer after,
            String note,
            UUID preview) {

        Retake(UUID sceneId, Integer after, String note) {
            this(sceneId, after, note, null);
        }

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Retake[sceneId=" + sceneId + ", after=" + after + "]";
        }
    }

    /** One item to be made again, and what with. */
    private record Change(Item item, FilmTake.With asked) {
    }

    private final FilmService films;
    private final FilmStore store;
    private final FilmViews views;
    private final SystemRuns runs;
    private final CreditAccounts credits;
    private final FilmRunner runner;
    private final FilmScripts scripts;
    private final FilmProperties properties;
    private final Clock clock;

    FilmActions(FilmService films, FilmStore store, FilmViews views, SystemRuns runs, CreditAccounts credits,
            FilmRunner runner, FilmScripts scripts, FilmProperties properties, Clock clock) {
        this.films = films;
        this.store = store;
        this.views = views;
        this.runs = runs;
        this.credits = credits;
        this.runner = runner;
        this.scripts = scripts;
        this.properties = properties;
        this.clock = clock;
    }

    /** Agrees to the price of the storyboard, for a film that waits for it. */
    public void storyboard(UUID ownerId, UUID filmId, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            FilmSituation now = views.situation(content, true);
            FilmSituation.Offer offer = now.offer(Action.STORYBOARD).orElse(null);
            if (offer == null) {
                if (content.film().shootStartedAt() == null && now.working()) {
                    return true;
                }
                throw notOffered();
            }
            long price = agreed(offer.credits(), agreedCredits);
            requireBalance(ownerId, price);
            if (!store.change(filmId, FilmSituation.spent(content, false) + price, content.film().updatedAt(),
                    List.of(), clock.instant())) {
                return false;
            }
            runner.advance(filmId);
            return true;
        });
    }

    /**
     * Starts the shoot: offered, length, price, balance, clip region, then the one mark. Refused when the words of a
     * card changed while the press was decided: once the shoot began they are closed.
     */
    public void shoot(UUID ownerId, UUID filmId, Long agreedCredits) {
        AtomicReference<List<String>> read = new AtomicReference<>();
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            // Before any price is asked. The planned length: the join cuts each clip to its scene.
            int seconds = content.scenes().stream().mapToInt(Film.Scene::seconds).sum();
            if (content.film().shootStartedAt() == null && seconds > ScriptRules.HIGHEST_WISHED_SECONDS) {
                throw new ConflictException(new LocalizedMessage("film.tooLong", seconds,
                        ScriptRules.HIGHEST_WISHED_SECONDS), "FILM_TOO_LONG");
            }
            FilmSituation now = views.situation(content, true);
            if (content.film().shootStartedAt() != null) {
                if (now.working()) {
                    return true;
                }
                throw notOffered();
            }
            List<String> cards = content.scenes().stream().map(Film.Scene::cardText).toList();
            if (!read.compareAndSet(null, cards) && !cards.equals(read.get())) {
                throw new ConflictException(new LocalizedMessage("film.card.changed"), "FILM_BUSY");
            }
            FilmSituation.Offer offer = now.offer(Action.SHOOT)
                    .orElseThrow(() -> new ConflictException(new LocalizedMessage("film.notReady"), "FILM_NOT_READY"));
            long price;
            try {
                price = agreed(offer.credits(), agreedCredits);
                requireBalance(ownerId, price);
            } catch (FilmPriceChangedException | InsufficientCreditsException refused) {
                // Another press may have started the shoot, and been charged, since the film was read.
                if (films.get(ownerId, filmId).film().shootStartedAt() != null) {
                    return true;
                }
                throw refused;
            }
            runs.requireClipRegion();
            if (!store.markShootStarted(ownerId, filmId, price, content.film().updatedAt(), clock.instant())) {
                return false;
            }
            runner.advance(filmId);
            return true;
        });
    }

    /** Makes the failed or missing items again and goes on. */
    public void resume(UUID ownerId, UUID filmId, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            FilmSituation now = views.situation(content, true);
            FilmSituation.Offer offer = now.offer(Action.RESUME).orElse(null);
            if (offer == null) {
                // At work on another item alone, the failed ones this press is for would stay failed.
                boolean left = (content.film().shootStartedAt() == null ? FilmSituation.storyboardItems(content)
                        : FilmSituation.boardAtWork(content) || SceneTakes.begun(content)
                                ? FilmSituation.shootItems(content) : List.<Item>of())
                        .stream().anyMatch(item -> FilmSituation.state(content, item) == ItemState.FAILED);
                if (now.working() && !left) {
                    return true;
                }
                throw notOffered();
            }
            if (content.film().scriptState() == Film.ScriptState.FAILED) {
                if (scripts.rewrite(ownerId, filmId)) {
                    runner.write(filmId);
                }
                return true;
            }
            long price = agreed(offer.credits(), agreedCredits);
            requireBalance(ownerId, price);
            boolean shoot = content.film().shootStartedAt() != null;
            // A resume of the finishing runs alone leads to no clip.
            if (shoot && FilmSituation.shootItems(content).stream().anyMatch(item -> item.kind() == FilmTake.Kind.CLIP
                    && FilmSituation.state(content, item) != ItemState.DONE)) {
                runs.requireClipRegion();
            }
            long total = FilmSituation.spent(content, shoot) + price;
            List<FilmStore.Wish> failed = Stream
                    .of(FilmSituation.storyboardItems(content), FilmSituation.shootItems(content))
                    .flatMap(List::stream)
                    // Also a finishing step that is out of date: the steps after it cannot start from it.
                    .filter(item -> FilmSituation.state(content, item) == ItemState.FAILED
                            || FilmSituation.state(content, item) == ItemState.DONE
                                    && FilmSituation.stale(content, item))
                    .map(item -> wish(content, item, null))
                    .toList();
            Instant seen = content.film().updatedAt();
            // On the reading it was decided on: a scene shot again or another clip chosen meanwhile changes the price.
            boolean stored = shoot ? store.changeShoot(filmId, total, seen, failed, clock.instant())
                    : store.change(filmId, total, seen, failed, clock.instant());
            if (!stored) {
                return false;
            }
            runner.advance(filmId);
            return true;
        });
    }

    /**
     * Puts a finished film together again from the lines and clips in use: only the steps that no longer match them
     * are made and paid. {@code after} is the number of tries of the steps the member saw, so that a late press makes
     * nothing; one that finds a rebuild under way adds nothing.
     */
    public void rebuild(UUID ownerId, UUID filmId, Integer after, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            FilmSituation now = views.situation(content, true);
            FilmSituation.Offer offer = now.offer(Action.REBUILD).orElse(null);
            if (offer == null) {
                if (FilmSituation.finished(content) && FilmSituation.building(content)) {
                    return true;
                }
                throw notOffered();
            }
            if (!Objects.equals(after, FilmSituation.finishingTries(content))) {
                throw notOffered();
            }
            long price = agreed(offer.credits(), agreedCredits);
            requireBalance(ownerId, price);
            // Nothing else of a finished film is left to pay. A step still wished for is in the price already.
            List<FilmStore.Wish> wishes = FilmSituation.toBuild(content).stream()
                    .filter(step -> FilmSituation.state(content, step) != ItemState.PENDING)
                    .map(step -> wish(content, step, null))
                    .toList();
            if (!store.changeShoot(filmId, FilmSituation.spent(content, true) + price, content.film().updatedAt(),
                    wishes, clock.instant())) {
                return false;
            }
            runner.advance(filmId);
            return true;
        });
    }

    /**
     * Shoots scenes again, all of them in one press for one price or, when one of them cannot be, none. While the film
     * is shot for the first time only failed scenes are, and a card never is.
     */
    public void reshoot(UUID ownerId, UUID filmId, List<Retake> scenes, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            if (content.film().shootStartedAt() == null || scenes == null || scenes.isEmpty()
                    || !scenes.stream().allMatch(asked -> asked != null && content.castScenes().stream()
                            .anyMatch(scene -> scene.id().equals(asked.sceneId())))) {
                throw notOffered();
            }
            if (SceneTakes.begun(content)) {
                return shootMore(content, scenes, agreedCredits);
            }
            if (scenes.stream().anyMatch(asked -> asked.note() != null || asked.preview() != null)) {
                throw notOffered();
            }
            shootFailed(content, scenes, agreedCredits);
            return true;
        });
    }

    /**
     * One more clip of each scene: offered, at rest, seen, price, balance, clip region, then the wishes. The next clip
     * opens on the picture the one in use opened on, or on the preview the press names, which must be the scene's
     * present one. False when the film changed meanwhile.
     */
    private boolean shootMore(Film.Content content, List<Retake> scenes, Long agreedCredits) {
        FilmSituation now = views.situation(content, true);
        if (!SceneTakes.open(content, now.shootPrice())
                || scenes.stream().map(Retake::sceneId).distinct().count() != scenes.size()) {
            throw notOffered();
        }
        List<FilmStore.Wish> wishes = new ArrayList<>();
        for (Retake asked : scenes) {
            if (SceneTakes.changing(content, asked.sceneId())) {
                throw running();
            }
            Item clip = new Item(FilmTake.Kind.CLIP, asked.sceneId());
            requireSeen(content, clip, asked.after());
            UUID picture = (asked.preview() == null ? SceneTakes.shown(content, asked.sceneId())
                    : SceneTakes.preview(content, asked.sceneId())
                            .filter(preview -> preview.id().equals(asked.preview())))
                    .orElseThrow(FilmActions::notOffered).id();
            wishes.add(wish(content, clip, new FilmTake.With(null, null,
                    note(asked.note(), FilmSituation.with(content, clip).note()), null, List.of(picture))));
        }
        Long one = views.clipPrice(content.film());
        long price = agreed(one == null ? null : one * scenes.size(), agreedCredits);
        requireBalance(content.film().ownerId(), price);
        runs.requireClipRegion();
        UUID filmId = content.film().id();
        long total = FilmSituation.spent(content, true) + leftOfShoot(content, now) + price;
        if (!store.changeShoot(filmId, total, content.film().updatedAt(), wishes, clock.instant())) {
            return false;
        }
        runner.advance(filmId);
        return true;
    }

    /**
     * What is left to pay of the shoot beside a new clip. Of a film not finished yet also the steps made from its
     * clips: they go out of date with the first new clip, and must not use up the price of the next one.
     */
    private long leftOfShoot(Film.Content content, FilmSituation now) {
        Long left = now.shootPrice();
        if (!FilmSituation.finished(content)) {
            for (Item step : FilmSituation.finishingItems(content)) {
                if (left != null && step.kind() != FilmTake.Kind.TRACK && !FilmSituation.left(content, step)) {
                    Long one = views.itemPrice(content, step);
                    left = one == null ? null : left + one;
                }
            }
        }
        if (left == null) {
            throw new FilmPriceChangedException(null);
        }
        return left;
    }

    /**
     * Puts a made clip of a scene in use, for nothing; one on its way no longer replaces it by itself. The film is
     * then offered to be put together again where it no longer matches.
     */
    public void choose(UUID ownerId, UUID filmId, UUID sceneId, UUID takeId) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            if (SceneTakes.made(content, sceneId).stream().noneMatch(take -> take.id().equals(takeId))
                    || !SceneTakes.choosable(content, views.situation(content, true).shootPrice())) {
                throw notOffered();
            }
            return store.choose(filmId, takeId, content.film().updatedAt(), clock.instant());
        });
    }

    /**
     * Shoots failed scenes again while others go on: offered, price, balance, clip region, then the wish. The agreed
     * total stays, as the failed tries were given back. A scene a first press already took adds nothing.
     */
    private void shootFailed(Film.Content content, List<Retake> scenes, Long agreedCredits) {
        Long shootPrice = views.situation(content, true).shootPrice();
        List<FilmStore.Wish> failed = new ArrayList<>();
        Set<UUID> named = new HashSet<>();
        for (Retake asked : scenes) {
            UUID sceneId = asked.sceneId();
            if (!named.add(sceneId)) {
                continue;
            }
            Item clip = new Item(FilmTake.Kind.CLIP, sceneId);
            if (FilmSituation.changing(content, new Item(FilmTake.Kind.PICTURE, sceneId))) {
                // Were the new picture to fail, the clip would be paid for and open on the one to be replaced.
                throw running();
            }
            if (FilmSituation.reshootable(content, sceneId, shootPrice)) {
                // A late press for an earlier failure must not start one more try.
                requireSeen(content, clip, asked.after());
                failed.add(wish(content, clip, null));
            } else if (!alreadyTaken(content, clip)) {
                throw notOffered();
            }
        }
        if (failed.isEmpty()) {
            return;
        }
        Long one = views.clipPrice(content.film());
        requireBalance(content.film().ownerId(), agreed(one == null ? null : one * failed.size(), agreedCredits));
        runs.requireClipRegion();
        store.askAgain(content.film().id(), true, null, failed, clock.instant());
        runner.advance(content.film().id());
    }

    /** The note typed, cleaned: {@code null} keeps the one in use, an empty one removes it. */
    private static String note(String typed, String inUse) {
        if (typed == null) {
            return inUse;
        }
        String cleaned = ScriptCheck.typed(typed, MAX_NOTE);
        return cleaned.isEmpty() ? null : cleaned;
    }

    /**
     * Makes one sheet, place, scene picture or line's sound again. {@code after} is the number of tries the member saw,
     * so that a repeated or late press changes nothing. A note, not for a line: {@code null} keeps the one in use, an
     * empty one returns to the first description. That of a sheet or place is its look.
     */
    public void redo(UUID ownerId, UUID filmId, UUID itemId, Redone kind, String note, Integer after,
            Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            if (kind == null) {
                throw notOffered();
            }
            Item item = switch (kind) {
                case PICTURE -> new Item(FilmTake.Kind.PICTURE,
                        require(content.scenes().stream().map(Film.Scene::id), itemId));
                case LINE -> new Item(FilmTake.Kind.LINE,
                        require(content.lines().stream().map(Film.Line::id), itemId));
                case CHARACTER -> new Item(FilmTake.Kind.CHARACTER,
                        require(content.characters().stream().map(Film.Cast::id), itemId));
                case PLACE -> new Item(FilmTake.Kind.PLACE,
                        require(content.places().stream().map(Film.Place::id), itemId));
            };
            FilmSituation now = views.situation(content, true);
            requireShootRested(content, now);
            requireAtRest(content, item);
            requireSeen(content, item, after);
            requireRedoable(content, now, List.of(item));
            if (note != null && kind == Redone.LINE) {
                throw unprocessable(new LocalizedMessage("film.note.notTaken"), "FILM_NOTE_NOT_TAKEN");
            }
            FilmTake.With with = FilmSituation.with(content, item);
            return change(content, now, List.of(new Change(item, new FilmTake.With(with.words(), with.voice(),
                    note(note, with.note()), with.all(), null))), agreedCredits);
        });
    }

    /**
     * Tries a change on the picture of a cast scene of a finished film: one picture is drawn and no clip is made. It
     * takes the place of an earlier preview once it is drawn. {@code after} is the number of tries the member saw of
     * the picture, so that a repeated press draws nothing more.
     */
    public void preview(UUID ownerId, UUID filmId, UUID sceneId, String change, Integer after, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            Item picture = new Item(FilmTake.Kind.PICTURE,
                    require(content.castScenes().stream().map(Film.Scene::id), sceneId));
            FilmSituation now = views.situation(content, true);
            if (!FilmSituation.finished(content)) {
                throw notOffered();
            }
            String typed = typedChange(change);
            requireSceneAtRest(content, picture);
            requireSeen(content, picture, after);
            if (!SceneTakes.previewable(content, now.storyboardPrice())) {
                throw notOffered();
            }
            return change(content, now, List.of(new Change(picture, tried(typed))), agreedCredits);
        });
    }

    private static FilmTake.With tried(String change) {
        return new FilmTake.With(null, null, change, null, null, true);
    }

    /** Neither the picture nor the clip of a shot scene is being made or waits to be. */
    private static void requireSceneAtRest(Film.Content content, Item picture) {
        if (SceneTakes.changing(content, picture.id())) {
            throw running();
        }
        requireAtRest(content, picture);
    }

    private static String typedChange(String change) {
        String typed = ScriptCheck.typed(Objects.requireNonNullElse(change, ""), MAX_NOTE);
        if (typed.isEmpty()) {
            throw unprocessable(new LocalizedMessage("film.look.missing"), "FILM_LOOK_MISSING");
        }
        return typed;
    }

    /**
     * Changes how a character or place looks, or, with no {@code subjectId}, gives one change to every scene, in one
     * press for one price. The subject is drawn first, then each scene picture that shows it and has been tried.
     * {@code after} is the number of tries the member saw of the subject. Once the film is finished only a subject
     * can be changed, and the pictures drawn are previews, none of them of a card; between the start of the shoot and
     * then nothing can.
     */
    public void look(UUID ownerId, UUID filmId, UUID subjectId, String change, Integer after, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            boolean finished = FilmSituation.finished(content);
            if (content.film().shootStartedAt() != null && (!finished || subjectId == null)) {
                throw notOffered();
            }
            Item subject = subjectId == null ? null : subject(content, subjectId);
            if (finished && !SceneTakes.lookable(content, subject)) {
                throw notOffered();
            }
            FilmSituation now = views.situation(content, true);
            if (subject != null) {
                requireAtRest(content, subject);
                requireSeen(content, subject, after);
            }
            if (finished ? !SceneTakes.previewable(content, now.storyboardPrice())
                    : !FilmSituation.boardOpen(content, now.storyboardPrice())) {
                throw notOffered();
            }
            String typed = typedChange(change);
            List<Item> pictures;
            if (subject == null) {
                pictures = content.scenes().stream().map(scene -> new Item(FilmTake.Kind.PICTURE, scene.id())).toList();
            } else {
                pictures = finished ? SceneTakes.lookPictures(content, subject)
                        : FilmSituation.showing(content, subject);
            }
            Stream<Item> tried = pictures.stream()
                    .filter(picture -> FilmSituation.newest(content, picture).isPresent());
            List<Change> changes = new ArrayList<>();
            if (subject != null) {
                if (typed.equalsIgnoreCase(FilmSituation.with(content, subject).note())) {
                    throw unchangedLook();
                }
                changes.add(new Change(subject, new FilmTake.With(null, null, typed)));
                if (finished) {
                    tried.forEach(picture -> {
                        requireSceneAtRest(content, picture);
                        changes.add(new Change(picture, tried(typed)));
                    });
                } else {
                    requireRedoable(content, now, List.of(subject));
                    tried.forEach(picture -> {
                        FilmTake.With with = FilmSituation.with(content, picture);
                        changes.add(new Change(picture,
                                new FilmTake.With(null, null, with.note(), with.all(), null)));
                    });
                }
            } else {
                tried.filter(picture -> !typed.equalsIgnoreCase(FilmSituation.with(content, picture).all()))
                        .forEach(picture -> changes.add(new Change(picture, new FilmTake.With(null, null,
                                FilmSituation.with(content, picture).note(), typed, null))));
                if (changes.isEmpty()) {
                    throw unchangedLook();
                }
            }
            // Also one about to be repeated by itself: that try would be made, and paid, without the change.
            changes.forEach(wished -> requireAtRest(content, wished.item()));
            return change(content, now, changes, agreedCredits);
        });
    }

    /** Gives a card other words until the shoot begins, for nothing; the same words again store nothing. */
    public void rewriteCard(UUID ownerId, UUID filmId, UUID sceneId, String words) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            Film.Scene card = content.scenes().stream()
                    .filter(scene -> scene.id().equals(sceneId) && FilmSituation.cardTextOpen(content, scene))
                    .findFirst().orElseThrow(FilmActions::notOffered);
            CardText typed = CardText.of(Objects.requireNonNullElse(words, ""));
            if (!typed.broken().isEmpty()) {
                throw unprocessable(refusal(typed.broken().getFirst()), "FILM_CARD_TEXT");
            }
            return typed.text().equals(card.cardText())
                    || store.rewriteCard(filmId, sceneId, typed.text(), content.film().updatedAt(), clock.instant());
        });
    }

    private static LocalizedMessage refusal(CardText.Rule rule) {
        return switch (rule) {
            case ONE_LINE -> new LocalizedMessage("film.card.oneLine");
            case A_WORD -> new LocalizedMessage("film.card.word");
            case LENGTH -> new LocalizedMessage("film.card.length", ScriptRules.MAX_CARD_TEXT);
            case CHARACTERS -> new LocalizedMessage("film.card.characters");
        };
    }

    /** Gives a line other words, which are read again in the voice in use. */
    public void rewrite(UUID ownerId, UUID filmId, UUID lineId, String words, Integer after, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            Item item = new Item(FilmTake.Kind.LINE, require(content.lines().stream().map(Film.Line::id), lineId));
            FilmSituation now = views.situation(content, true);
            requireShootRested(content, now);
            requireAtRest(content, item);
            requireSeen(content, item, after);
            requireRedoable(content, now, List.of(item));
            FilmTake.With with = FilmSituation.with(content, item);
            String typed = ScriptCheck.typed(Objects.requireNonNullElse(words, ""), ScriptRules.MAX_LINE);
            if (typed.isEmpty() || typed.equalsIgnoreCase(with.words())) {
                throw unprocessable(new LocalizedMessage("film.words.unchanged"), "FILM_WORDS_UNCHANGED");
            }
            return change(content, now,
                    List.of(new Change(item, new FilmTake.With(typed, with.voice(), null))), agreedCredits);
        });
    }

    /**
     * Gives a speaker, a character's id or the narrator, another voice: every line of theirs that has another one is
     * read again, for one price.
     */
    public void voice(UUID ownerId, UUID filmId, String who, String voice, Long agreedCredits) {
        decide(() -> {
            Film.Content content = films.get(ownerId, filmId);
            List<Item> spoken = content.lines().stream()
                    .filter(line -> line.speakerId() == null ? ScriptRules.NARRATOR.equals(who)
                            : line.speakerId().toString().equals(who))
                    .map(line -> new Item(FilmTake.Kind.LINE, line.id()))
                    .toList();
            if (spoken.isEmpty() || properties.voices().stream().noneMatch(it -> it.id().equals(voice))) {
                throw notOffered();
            }
            FilmSituation now = views.situation(content, true);
            requireShootRested(content, now);
            spoken.forEach(item -> requireAtRest(content, item));
            List<Change> changes = spoken.stream()
                    .filter(item -> !voice.equals(FilmSituation.with(content, item).voice()))
                    .map(item -> new Change(item,
                            new FilmTake.With(FilmSituation.with(content, item).words(), voice, null)))
                    .toList();
            if (changes.isEmpty()) {
                throw notOffered();
            }
            requireRedoable(content, now, changes.stream().map(Change::item).toList());
            return change(content, now, changes, agreedCredits);
        });
    }

    /**
     * The one end of a change: price, balance, then the wishes. An item that has a result adds its price to the total,
     * all from the one reading of the film; one without a result is in the agreed total already.
     */
    private boolean change(Film.Content content, FilmSituation now, List<Change> changes, Long agreedCredits) {
        long price = 0;
        long again = 0;
        boolean raises = false;
        for (Change change : changes) {
            Long one = views.itemPrice(content, change.item());
            if (one == null) {
                throw new FilmPriceChangedException(null);
            }
            price += one;
            if (FilmSituation.result(content, change.item()).isPresent()) {
                again += one;
                raises = true;
            }
        }
        agreed(price, agreedCredits);
        requireBalance(content.film().ownerId(), price);
        Long total = raises ? FilmSituation.spent(content, false) + now.storyboardPrice() + again : null;
        List<FilmStore.Wish> wishes = changes.stream()
                .map(it -> wish(content, it.item(), it.asked()))
                .toList();
        UUID filmId = content.film().id();
        Instant seen = content.film().updatedAt();
        boolean stored = content.film().shootStartedAt() == null
                ? store.change(filmId, total, seen, wishes, clock.instant())
                : store.changeShot(filmId, total, seen, wishes, clock.instant());
        if (!stored) {
            return false;
        }
        runner.advance(filmId);
        return true;
    }

    private static FilmStore.Wish wish(Film.Content content, Item item, FilmTake.With asked) {
        FilmTake newest = FilmSituation.newest(content, item).orElseThrow();
        return new FilmStore.Wish(newest.id(), newest.status(), asked);
    }

    /** Decides a press again while its write finds the film changed. */
    private static void decide(BooleanSupplier press) {
        for (int decision = 0; decision < DECISIONS; decision++) {
            if (press.getAsBoolean()) {
                return;
            }
        }
        throw busy();
    }

    private static ConflictException busy() {
        return new ConflictException(new LocalizedMessage("film.busy"), "FILM_BUSY");
    }

    private static UUID require(Stream<UUID> ids, UUID wanted) {
        return ids.filter(id -> id.equals(wanted)).findFirst().orElseThrow(FilmActions::notOffered);
    }

    /**
     * Once the shoot began, the storyboard is changed only while no clip or finishing run is under way; that of a
     * finished film also beside its clips.
     */
    private static void requireShootRested(Film.Content content, FilmSituation now) {
        if (content.film().shootStartedAt() != null && FilmSituation.shootAtWork(content, now.shootPrice())) {
            throw notOffered();
        }
    }

    /**
     * Nothing is changed on an item that is being made or waits to be, nor on one whose change would mix old and new.
     */
    private static void requireAtRest(Film.Content content, Item item) {
        ItemState state = FilmSituation.state(content, item);
        if (state == ItemState.RUNNING || state == ItemState.PENDING || FilmSituation.mixed(content, item)) {
            throw running();
        }
    }

    private static Item subject(Film.Content content, UUID id) {
        if (content.places().stream().anyMatch(place -> place.id().equals(id))) {
            return new Item(FilmTake.Kind.PLACE, id);
        }
        return new Item(FilmTake.Kind.CHARACTER, require(content.characters().stream().map(Film.Cast::id), id));
    }

    private static ConflictException running() {
        return new ConflictException(new LocalizedMessage("film.item.running"), "FILM_ITEM_RUNNING");
    }

    private static UnprocessableEntityException unchangedLook() {
        return unprocessable(new LocalizedMessage("film.look.unchanged"), "FILM_LOOK_UNCHANGED");
    }

    private static void requireSeen(Film.Content content, Item item, Integer after) {
        if (!Objects.equals(after, FilmSituation.newest(content, item).map(FilmTake::tryNumber).orElse(0))) {
            throw notOffered();
        }
    }

    private static void requireRedoable(Film.Content content, FilmSituation now, List<Item> items) {
        if (!items.stream().allMatch(item -> FilmSituation.redoable(content, item, now.storyboardPrice(),
                now.shootPrice()))) {
            throw notOffered();
        }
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

    static ConflictException notOffered() {
        return new ConflictException(new LocalizedMessage("film.action.notOffered"), "FILM_ACTION_NOT_OFFERED");
    }

    private static UnprocessableEntityException unprocessable(LocalizedMessage message, String code) {
        return new UnprocessableEntityException(message, code);
    }
}
