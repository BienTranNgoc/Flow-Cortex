package com.flowcortex.film.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Where a film stands, read from its rows and its prices and stored nowhere: its status, what may start next and
 * what its owner may press. The driver, the view and the presses all ask here.
 *
 * @param next            the items that may start now, in the order they are made; empty unless {@code move} is
 *                        {@code START}
 * @param storyboardPrice the price of the storyboard items not made yet, or {@code null} when unknown
 * @param shootPrice      the price of the clips not made yet and the finishing runs, or {@code null} when unknown
 */
public record FilmSituation(Status status, Move move, List<Item> next, List<Offer> offers, Long storyboardPrice,
        Long shootPrice) {

    /** A failure with one of these stops new starts: the next item would most likely fail the same way. */
    private static final Set<String> STOP_CODES = Set.of("insufficient_credits", "price_changed", "start_lost");

    public enum Status {
        DRAFTING, STORYBOARD, SHOOTING, FINISHING, DONE, FAILED
    }

    /** {@code REST} means nothing happens until the owner presses. */
    public enum Move {
        WRITE, START, WAIT, REST
    }

    public enum Action {
        STORYBOARD, SHOOT, RESUME, REBUILD
    }

    /** A press the owner has, at the price it needs; {@code credits} is {@code null} while no price is known. */
    public record Offer(Action action, Long credits) {
    }

    /** One thing to be made: the id is a character, place, scene, line or, for a step of the finishing, the film. */
    public record Item(FilmTake.Kind kind, UUID id) {
    }

    public enum ItemState {
        PENDING, RUNNING, DONE, FAILED
    }

    /** The sheets, places, scene pictures and lines, in the order they are made. */
    public static List<Item> storyboardItems(Film.Content content) {
        return Stream.of(
                        content.characters().stream().map(it -> new Item(FilmTake.Kind.CHARACTER, it.id())),
                        content.places().stream().map(it -> new Item(FilmTake.Kind.PLACE, it.id())),
                        content.scenes().stream().map(it -> new Item(FilmTake.Kind.PICTURE, it.id())),
                        content.lines().stream().map(it -> new Item(FilmTake.Kind.LINE, it.id())))
                .flatMap(items -> items)
                .toList();
    }

    /** The clips in scene order, then the steps of the finishing. A card has no clip. */
    public static List<Item> shootItems(Film.Content content) {
        return Stream.concat(content.castScenes().stream().map(FilmSituation::shot), finishingItems(content).stream())
                .toList();
    }

    /** What the film plays of a scene: its clip, or the picture of a card. */
    public static Item shot(Film.Scene scene) {
        return new Item(scene.card() ? FilmTake.Kind.PICTURE : FilmTake.Kind.CLIP, scene.id());
    }

    /** The steps of the finishing in the order they are made. */
    public static List<Item> finishingItems(Film.Content content) {
        List<FilmTake.Kind> steps = content.film().captioned()
                ? List.of(FilmTake.Kind.TRACK, FilmTake.Kind.JOIN, FilmTake.Kind.MIX, FilmTake.Kind.CUT)
                : List.of(FilmTake.Kind.TRACK, FilmTake.Kind.CUT);
        return steps.stream().map(kind -> new Item(kind, content.film().id())).toList();
    }

    public static List<FilmTake> tries(Film.Content content, Item item) {
        return content.takes().stream()
                .filter(take -> take.kind() == item.kind() && take.itemId().equals(item.id()))
                .toList();
    }

    /** The succeeded try in use: what the item shows and what later items are made from. */
    public static Optional<FilmTake> result(Film.Content content, Item item) {
        return SceneTakes.inUse(tries(content, item));
    }

    public static Optional<FilmTake> newest(Film.Content content, Item item) {
        return tries(content, item).stream().max(Comparator.comparingInt(FilmTake::tryNumber));
    }

    /**
     * A try that a press wishes to be followed, also a succeeded one, reads as not made yet, and so does a failed one
     * that the item's own repeat is going to follow.
     */
    public static ItemState state(Film.Content content, Item item) {
        Optional<FilmTake> newest = newest(content, item);
        if (newest.filter(FilmSituation::open).isPresent()) {
            return ItemState.RUNNING;
        }
        if (newest.filter(FilmTake::again).isPresent()) {
            return ItemState.PENDING;
        }
        if (result(content, item).isPresent()) {
            return ItemState.DONE;
        }
        return newest.filter(take -> !repeatsByItself(take)).isPresent() ? ItemState.FAILED : ItemState.PENDING;
    }

    /**
     * What an item is made from: for a scene picture its sheets, in the scene's order, then its place; for a clip
     * its picture; for the voice track the lines; for the join the shots; for the mix the join and the voice track; for
     * the finished film its mix, or the voice track and the shots when it has none. Empty for every other item.
     */
    public static List<Item> sources(Film.Content content, Item item) {
        return switch (item.kind()) {
            case PICTURE -> content.scenes().stream()
                    .filter(scene -> scene.id().equals(item.id()))
                    .flatMap(scene -> Stream.concat(
                            scene.characterIds().stream().distinct()
                                    .map(id -> new Item(FilmTake.Kind.CHARACTER, id)),
                            Stream.of(new Item(FilmTake.Kind.PLACE, scene.placeId()))))
                    .toList();
            case CLIP -> List.of(new Item(FilmTake.Kind.PICTURE, item.id()));
            case TRACK -> content.lines().stream().map(line -> new Item(FilmTake.Kind.LINE, line.id())).toList();
            case JOIN -> shots(content);
            case MIX -> List.of(new Item(FilmTake.Kind.JOIN, item.id()), new Item(FilmTake.Kind.TRACK, item.id()));
            case CUT -> content.film().captioned() ? List.of(new Item(FilmTake.Kind.MIX, item.id()))
                    : Stream.concat(Stream.of(new Item(FilmTake.Kind.TRACK, item.id())), shots(content).stream())
                            .toList();
            case CHARACTER, PLACE, LINE -> List.of();
        };
    }

    private static List<Item> shots(Film.Content content) {
        return content.scenes().stream().map(FilmSituation::shot).toList();
    }

    /** Whether the film was put together once: from then on it can be watched, whatever is made again. */
    public static boolean finished(Film.Content content) {
        return made(content, FilmTake.Kind.CUT, content.film().id());
    }

    /**
     * Whether a made finishing step no longer matches what is in use: a source has another try in use than the one it
     * was made from, or is out of date itself. A step with no record of its sources is out of date once a source in
     * use ended after that step was taken.
     */
    public static boolean stale(Film.Content content, Item step) {
        if (!finishing(step.kind())) {
            return false;
        }
        FilmTake made = result(content, step).orElse(null);
        if (made == null) {
            return false;
        }
        List<UUID> madeFrom = made.madeWith() == null ? null : made.madeWith().sources();
        return sources(content, step).stream().anyMatch(source -> stale(content, source)
                || result(content, source)
                        .filter(now -> madeFrom != null ? !madeFrom.contains(now.id())
                                : now.finishedAt().isAfter(made.createdAt()))
                        .isPresent());
    }

    /**
     * The finishing steps that putting the film together again makes, in order: those not made or out of date. What a
     * rebuild costs and makes follows from this alone.
     */
    public static List<Item> toBuild(Film.Content content) {
        return finishingItems(content).stream()
                .filter(step -> result(content, step).isEmpty() || stale(content, step))
                .toList();
    }

    /** How often the finishing steps were tried in all: a press for a rebuild names it, so that a late one is known. */
    public static int finishingTries(Film.Content content) {
        return (int) content.takes().stream().filter(take -> finishing(take.kind())).count();
    }

    /** Whether a finishing step is being made or a press wishes it to be made again. */
    public static boolean building(Film.Content content) {
        return finishingItems(content).stream().anyMatch(step -> changing(content, step));
    }

    /**
     * Whether the stage's agreed total has still to cover the item: it is not made, or it is a finishing step that is
     * out of date before the film was put together once, without which no later step can start.
     */
    public static boolean left(Film.Content content, Item item) {
        return state(content, item) != ItemState.DONE || !finished(content) && stale(content, item);
    }

    private static boolean finishing(FilmTake.Kind kind) {
        return kind.ofShoot() && kind != FilmTake.Kind.CLIP;
    }

    /** The scene pictures that show a character or a place. */
    public static List<Item> showing(Film.Content content, Item subject) {
        return content.scenes().stream()
                .map(scene -> new Item(FilmTake.Kind.PICTURE, scene.id()))
                .filter(picture -> sources(content, picture).contains(subject))
                .toList();
    }

    /** Whether the item is being made or a press wishes it to be made again. */
    public static boolean changing(Film.Content content, Item item) {
        return newest(content, item).filter(take -> open(take) || take.again()).isPresent();
    }

    /**
     * Whether a change of the item now would mix old and new: a source of this picture is changing, or a picture that
     * shows this character or place is.
     */
    public static boolean mixed(Film.Content content, Item item) {
        List<Item> others = switch (item.kind()) {
            case CHARACTER, PLACE -> showing(content, item);
            case PICTURE -> sources(content, item);
            default -> List.of();
        };
        return others.stream().anyMatch(other -> changing(content, other));
    }

    /**
     * Whether a scene picture at rest was drawn from another sheet or place picture than the one in use now. Never
     * once the shoot has used it.
     */
    public static boolean behind(Film.Content content, Item item) {
        if (item.kind() != FilmTake.Kind.PICTURE || state(content, item) != ItemState.DONE
                || pictureUsed(content, item)) {
            return false;
        }
        FilmTake picture = result(content, item).orElseThrow();
        return sources(content, item).stream().anyMatch(source -> result(content, source)
                .filter(now -> !drawnFrom(content, picture, now))
                .isPresent());
    }

    /** Whether the shoot has used a scene picture: its clip is made or, for a card, the film was joined. */
    private static boolean pictureUsed(Film.Content content, Item picture) {
        boolean card = content.scenes().stream().anyMatch(scene -> scene.card() && scene.id().equals(picture.id()));
        return card ? finished(content) || made(content, FilmTake.Kind.JOIN, content.film().id())
                : made(content, FilmTake.Kind.CLIP, picture.id());
    }

    /**
     * Whether a picture was drawn from this try of a sheet or place, also through the picture it was itself drawn
     * from; one with no record of its sources was drawn from the first of each.
     */
    static boolean drawnFrom(Film.Content content, FilmTake picture, FilmTake source) {
        List<UUID> sources = picture.madeWith() == null ? null : picture.madeWith().sources();
        if (sources == null) {
            return tries(content, new Item(source.kind(), source.itemId())).stream()
                    .filter(take -> take.status() == FilmTake.Status.SUCCEEDED)
                    .noneMatch(take -> take.tryNumber() < source.tryNumber());
        }
        return sources.contains(source.id())
                || drawnOn(content, picture).anyMatch(from -> drawnFrom(content, from, source));
    }

    /** The scene picture a change was tried on; none for a picture drawn from sheets and a place. */
    static Stream<FilmTake> drawnOn(Film.Content content, FilmTake picture) {
        List<UUID> sources = picture.madeWith() == null || picture.madeWith().sources() == null ? List.of()
                : picture.madeWith().sources();
        return content.takes().stream()
                .filter(take -> take.kind() == FilmTake.Kind.PICTURE && sources.contains(take.id()));
    }

    /** What the next try of the item is made with, its sources as they are in this reading. */
    public static FilmTake.With toMake(Film.Content content, Item item) {
        FilmTake.With with = with(content, item);
        if (!recordsSources(item.kind())) {
            return with;
        }
        List<UUID> sources;
        if (item.kind() == FilmTake.Kind.CLIP) {
            sources = SceneTakes.toOpenOn(content, item);
        } else if (FilmTake.previews(with)) {
            sources = SceneTakes.toDrawOn(content, item);
        } else {
            sources = sources(content, item).stream()
                    .flatMap(source -> result(content, source).stream())
                    .map(FilmTake::id)
                    .toList();
        }
        return new FilmTake.With(with.words(), with.voice(), with.note(), with.all(), sources, with.preview());
    }

    private static boolean recordsSources(FilmTake.Kind kind) {
        return switch (kind) {
            case PICTURE, CLIP, TRACK, JOIN, MIX, CUT -> true;
            case CHARACTER, PLACE, LINE -> false;
        };
    }

    /** What the item's own rows say: how it is made before any change. */
    public static FilmTake.With row(Film.Content content, Item item) {
        if (item.kind() != FilmTake.Kind.LINE) {
            return new FilmTake.With(null, null, null);
        }
        return content.lines().stream()
                .filter(line -> line.id().equals(item.id()))
                .map(line -> new FilmTake.With(line.words(), content.characters().stream()
                        .filter(character -> character.id().equals(line.speakerId()))
                        .map(Film.Cast::voice)
                        .findFirst().orElse(content.film().narratorVoice()), null))
                .findFirst().orElseThrow();
    }

    /**
     * What the item is made with now. Made and at rest: what the result was made with, so that a failed change shows
     * nothing of itself. Otherwise what the newest try was asked to be followed by, else what it was made with.
     */
    public static FilmTake.With with(Film.Content content, Item item) {
        Optional<FilmTake.With> stored = state(content, item) == ItemState.DONE
                ? result(content, item).map(FilmTake::madeWith)
                : newest(content, item).map(take -> take.asked() != null ? take.asked() : take.madeWith());
        return stored.orElseGet(() -> row(content, item));
    }

    /**
     * One repeat for a storyboard item, never for a clip or a finishing run. A try that never got a run is not
     * repeated: its start may still be under way on another server, and both would be paid.
     */
    private static boolean repeatsByItself(FilmTake take) {
        return !take.kind().ofShoot() && take.tryNumber() == 1 && take.status() == FilmTake.Status.FAILED
                && take.runId() != null && take.finishedAt() != null && !stopCode(take.failureCode());
    }

    public static boolean stopCode(String code) {
        return code != null && STOP_CODES.contains(code);
    }

    public static boolean open(FilmTake take) {
        return take.status() == FilmTake.Status.STARTING || take.status() == FilmTake.Status.RUNNING;
    }

    /** Whether something of the try is still to be recorded: it is open, or its run has not been read to its end. */
    public static boolean unsettled(FilmTake take) {
        return open(take) || take.runId() != null && take.finishedAt() == null;
    }

    /** The credits the tries of the storyboard, or of the shoot, have cost. */
    public static long spent(Film.Content content, boolean shoot) {
        return content.takes().stream()
                .filter(take -> take.kind().ofShoot() == shoot)
                .filter(take -> take.credits() != null)
                .mapToLong(FilmTake::credits)
                .sum();
    }

    /** Whether what is left fits the price the owner agreed to for the stage. */
    public static boolean covered(Film.Content content, boolean shoot, Long price) {
        Long agreed = shoot ? content.film().shootAgreedCredits() : content.film().ceilingCredits();
        return agreed != null && price != null && spent(content, shoot) + price <= agreed;
    }

    /** How many items of a kind one film makes at once. */
    private static int atOnce(FilmTake.Kind kind) {
        return switch (kind) {
            case CHARACTER, PLACE -> 4;
            case PICTURE -> 8;
            case LINE -> 3;
            case CLIP -> 6;
            case TRACK, JOIN, MIX, CUT -> 1;
        };
    }

    /** Whether everything the item is made from is made, up to date, and none of it is being replaced. */
    private static boolean sourcesMade(Film.Content content, Item item) {
        return switch (item.kind()) {
            case CHARACTER, PLACE, LINE -> true;
            case PICTURE, CLIP, JOIN, CUT -> sources(content, item).stream()
                    .allMatch(source -> usable(content, source));
            case TRACK -> shots(content).stream().allMatch(shot -> result(content, shot).isPresent())
                    && sources(content, item).stream().noneMatch(line -> changing(content, line));
            // Also no line under the voice track: the captions come from the mix and name what was read.
            case MIX -> sources(content, item).stream().allMatch(source -> usable(content, source))
                    && sources(content, new Item(FilmTake.Kind.TRACK, item.id())).stream()
                            .noneMatch(line -> changing(content, line));
        };
    }

    private static boolean usable(Film.Content content, Item source) {
        return result(content, source).isPresent() && !changing(content, source) && !stale(content, source);
    }

    private static boolean made(Film.Content content, FilmTake.Kind kind, UUID id) {
        return result(content, new Item(kind, id)).isPresent();
    }

    static boolean stopped(Film.Content content, List<Item> items) {
        return items.stream().anyMatch(item -> state(content, item) == ItemState.FAILED
                && newest(content, item).filter(take -> stopCode(take.failureCode())).isPresent());
    }

    /** The items that may start beside what is under way: sources made, no try still to be read, within the limits. */
    private static List<Item> startable(Film.Content content, List<Item> items) {
        if (stopped(content, items)) {
            return List.of();
        }
        Map<FilmTake.Kind, Integer> taken = new EnumMap<>(FilmTake.Kind.class);
        content.takes().stream().filter(FilmSituation::unsettled)
                .forEach(take -> taken.merge(take.kind(), 1, Integer::sum));
        List<Item> startable = new ArrayList<>();
        for (Item item : items) {
            if (taken.getOrDefault(item.kind(), 0) < atOnce(item.kind())
                    && state(content, item) == ItemState.PENDING
                    && tries(content, item).stream().noneMatch(FilmSituation::unsettled)
                    && sourcesMade(content, item)) {
                startable.add(item);
                taken.merge(item.kind(), 1, Integer::sum);
            }
        }
        return List.copyOf(startable);
    }

    /** Whether the failed clip of a scene can be shot again on its own, within the total already agreed to. */
    public static boolean reshootable(Film.Content content, UUID sceneId, Long shootPrice) {
        return content.film().shootStartedAt() != null
                && state(content, new Item(FilmTake.Kind.CLIP, sceneId)) == ItemState.FAILED
                && !stopped(content, shootItems(content))
                && covered(content, true, shootPrice);
    }

    /**
     * Whether a storyboard item can be made again, or its failed try made again, on its own: at rest, mixing nothing,
     * with the storyboard open to changes and, once the shoot began, only what the shoot has not used yet while the
     * shoot itself rests.
     */
    public static boolean redoable(Film.Content content, Item item, Long storyboardPrice, Long shootPrice) {
        ItemState state = state(content, item);
        return (state == ItemState.DONE || state == ItemState.FAILED)
                && boardOpen(content, storyboardPrice)
                && !mixed(content, item)
                && (content.film().shootStartedAt() == null
                        || unused(content, item) && !shootAtWork(content, shootPrice));
    }

    /** Whether nothing stopped the storyboard and what is left of it fits the agreed total. */
    public static boolean boardOpen(Film.Content content, Long storyboardPrice) {
        return !stopped(content, storyboardItems(content))
                && (covered(content, false, storyboardPrice) || restoredWhole(content));
    }

    /**
     * A storyboard with every item made and no agreed total, as a film back from the Trash has it: nothing of it is
     * left to start, and the press on an item agrees to a total again.
     */
    private static boolean restoredWhole(Film.Content content) {
        List<Item> board = storyboardItems(content);
        return content.film().ceilingCredits() == null && !board.isEmpty()
                && board.stream().allMatch(item -> state(content, item) == ItemState.DONE);
    }

    /**
     * A picture the shoot has not used yet, or a line while the voice track is not made. The lines of a finished film
     * are open again, for its next rebuild, but not while it is put together.
     */
    private static boolean unused(Film.Content content, Item item) {
        return switch (item.kind()) {
            case PICTURE -> !pictureUsed(content, item);
            case LINE -> finished(content) ? !building(content)
                    : !made(content, FilmTake.Kind.TRACK, content.film().id());
            default -> false;
        };
    }

    /**
     * Whether the shoot is under way or about to go on, so that nothing it reads may change. The lines of a finished
     * film change beside its clips: only its finishing closes them.
     */
    public static boolean shootAtWork(Film.Content content, Long shootPrice) {
        if (finished(content)) {
            return building(content);
        }
        return content.takes().stream().anyMatch(take -> take.kind().ofShoot() && open(take))
                || !next(content, true, shootItems(content), shootPrice).isEmpty();
    }

    /** Whether a step of the finishing may start now. */
    static boolean finishingNext(Film.Content content, Long shootPrice) {
        return next(content, true, shootItems(content), shootPrice).stream().anyMatch(item -> finishing(item.kind()));
    }

    /** The items that may start now within the price of their stage. */
    private static List<Item> next(Film.Content content, boolean shoot, List<Item> items, Long price) {
        // Also when it would cost nothing: a film in the Trash starts nothing.
        if (content.film().deletedAt() != null) {
            return List.of();
        }
        List<Item> startable = startable(content, items);
        // A made item asked for again starts also above the agreed total: its start then ends it without a charge
        // and leaves the earlier result, so that it holds the film for nothing.
        return covered(content, shoot, price) ? startable : price == null ? List.of()
                : startable.stream().filter(item -> result(content, item).isPresent()).toList();
    }

    /**
     * Whether the words of a card can be changed: from the first whole storyboard until the shoot began. Nothing that
     * is made before the shoot holds them, so a picture or line being made again closes nothing.
     */
    public static boolean cardTextOpen(Film.Content content, Film.Scene scene) {
        return scene.card() && content.film().shootStartedAt() == null
                && storyboardItems(content).stream().allMatch(item -> result(content, item).isPresent());
    }

    /** Whether a storyboard item is being made or waits to be made again. */
    public static boolean boardAtWork(Film.Content content) {
        return storyboardItems(content).stream().anyMatch(item -> changing(content, item));
    }

    /** As {@link #of(Film.Content, Long, Long, Long)} where the price of a rebuild does not matter. */
    public static FilmSituation of(Film.Content content, Long storyboardPrice, Long shootPrice) {
        return of(content, storyboardPrice, shootPrice, null);
    }

    /** {@code rebuildPrice} is the price of {@link #toBuild}, or {@code null} when unknown. */
    public static FilmSituation of(Film.Content content, Long storyboardPrice, Long shootPrice, Long rebuildPrice) {
        Film film = content.film();
        if (film.scriptState() == Film.ScriptState.WRITING) {
            return new FilmSituation(Status.DRAFTING, Move.WRITE, List.of(), List.of(), storyboardPrice, shootPrice);
        }
        if (film.scriptState() == Film.ScriptState.FAILED) {
            return new FilmSituation(Status.FAILED, Move.REST, List.of(), List.of(new Offer(Action.RESUME, 0L)),
                    storyboardPrice, shootPrice);
        }
        boolean shot = film.shootStartedAt() != null;
        // Changes of the storyboard of a shot film come first: no clip starts until they are done.
        boolean shoot = shot && !boardAtWork(content);
        List<Item> items = shoot ? shootItems(content) : storyboardItems(content);
        Long price = shoot ? shootPrice : storyboardPrice;
        boolean clipsMade = shoot && items.stream().filter(item -> item.kind() == FilmTake.Kind.CLIP)
                .allMatch(item -> state(content, item) == ItemState.DONE);
        Status stopped = clipsMade ? Status.FAILED : Status.STORYBOARD;
        boolean finished = finished(content);
        // A finished film works on both stages side by side, each within its own total.
        List<Item> next = finished
                ? Stream.concat(next(content, false, storyboardItems(content), storyboardPrice).stream(),
                        next(content, true, shootItems(content), shootPrice).stream()).toList()
                : next(content, shoot, items, price);
        // The board stays while only items that already have a result are made again.
        boolean drafting = !shot && items.stream().anyMatch(item -> result(content, item).isEmpty()
                && (state(content, item) == ItemState.RUNNING || next.contains(item)));
        Status working;
        if (finished) {
            // It can be watched, so what is made again never takes it back to an earlier stage.
            working = building(content) ? Status.FINISHING : Status.DONE;
        } else if (shoot) {
            working = clipsMade ? Status.FINISHING : Status.SHOOTING;
        } else {
            working = drafting ? Status.DRAFTING : Status.STORYBOARD;
        }
        Status status;
        Move move = Move.REST;
        Offer offer = null;
        if (!next.isEmpty()) {
            status = working;
            move = Move.START;
        } else if (content.takes().stream().anyMatch(FilmSituation::open)) {
            status = working;
            move = Move.WAIT;
        } else if (finished) {
            // A wished step whose source went out of date meanwhile can never start by itself: it holds the film no
            // longer and is part of the next rebuild.
            boolean sourcesRest = shoot && shots(content).stream().noneMatch(source -> changing(content, source));
            boolean held = building(content) && sourcesRest && shootPrice != null
                    && content.takes().stream().noneMatch(FilmSituation::unsettled);
            boolean rests = sourcesRest && !building(content) || held;
            status = held ? Status.DONE : working;
            offer = rests && !toBuild(content).isEmpty() ? new Offer(Action.REBUILD, rebuildPrice) : null;
        } else if (shot && !shoot) {
            // A change of a shot film that cannot start right now: nothing of the shoot is offered over it.
            status = working;
        } else if (items.stream().anyMatch(item -> state(content, item) == ItemState.FAILED)) {
            status = stopped;
            offer = new Offer(Action.RESUME, price);
        } else if (items.stream().allMatch(item -> state(content, item) == ItemState.DONE)) {
            // The storyboard: a shoot with everything made is a finished film.
            status = Status.STORYBOARD;
            offer = new Offer(Action.SHOOT, shootPrice);
        } else {
            status = stopped;
            offer = new Offer(shoot ? Action.RESUME : Action.STORYBOARD, price);
        }
        return new FilmSituation(status, move, move == Move.START ? next : List.of(),
                offer == null ? List.of() : List.of(offer), storyboardPrice, shootPrice);
    }

    public Optional<Offer> offer(Action action) {
        return offers.stream().filter(offer -> offer.action() == action).findFirst();
    }

    /** Whether the server is at work on the film, so that a repeated press has nothing to add. */
    public boolean working() {
        return move != Move.REST;
    }
}
