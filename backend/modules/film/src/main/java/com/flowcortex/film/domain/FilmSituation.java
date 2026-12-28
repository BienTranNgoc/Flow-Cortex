package com.flowcortex.film.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Where a film stands, read from its rows and two prices and stored nowhere: its status, what may start next and
 * what its owner may press. The driver, the view and the presses all ask here.
 *
 * @param next            the item to start, only when {@code move} is {@code START}
 * @param storyboardPrice the price of the storyboard items not made yet, or {@code null} when unknown
 * @param shootPrice      the price of the clips not made yet and the finishing run, or {@code null} when unknown
 */
public record FilmSituation(Status status, Move move, Item next, List<Offer> offers, Long storyboardPrice,
        Long shootPrice) {

    public enum Status {
        DRAFTING, STORYBOARD, SHOOTING, FINISHING, DONE, FAILED
    }

    /** {@code REST} means nothing happens until the owner presses. */
    public enum Move {
        WRITE, START, WAIT, REST
    }

    public enum Action {
        STORYBOARD, SHOOT, RESUME
    }

    /** A press the owner has, at the price it needs; {@code credits} is {@code null} while no price is known. */
    public record Offer(Action action, Long credits) {
    }

    /** One thing to be made: the id is a character, place, scene, line or, for the finished cut, the film. */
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

    /** The clips in scene order, then the voice track, then the finished film. */
    public static List<Item> shootItems(Film.Content content) {
        UUID film = content.film().id();
        return Stream.concat(
                        content.scenes().stream().map(scene -> new Item(FilmTake.Kind.CLIP, scene.id())),
                        Stream.of(new Item(FilmTake.Kind.TRACK, film), new Item(FilmTake.Kind.CUT, film)))
                .toList();
    }

    public static List<FilmTake> tries(Film.Content content, Item item) {
        return content.takes().stream()
                .filter(take -> take.kind() == item.kind() && take.itemId().equals(item.id()))
                .toList();
    }

    /** The newest succeeded try: what the item shows and what later items are made from. */
    public static Optional<FilmTake> result(Film.Content content, Item item) {
        return tries(content, item).stream()
                .filter(take -> take.status() == FilmTake.Status.SUCCEEDED)
                .max(Comparator.comparingInt(FilmTake::tryNumber));
    }

    public static Optional<FilmTake> newest(Film.Content content, Item item) {
        return tries(content, item).stream().max(Comparator.comparingInt(FilmTake::tryNumber));
    }

    public static ItemState state(Film.Content content, Item item) {
        Optional<FilmTake> newest = newest(content, item);
        if (newest.filter(FilmSituation::open).isPresent()) {
            return ItemState.RUNNING;
        }
        if (result(content, item).isPresent()) {
            return ItemState.DONE;
        }
        return newest.isPresent() ? ItemState.FAILED : ItemState.PENDING;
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

    public static FilmSituation of(Film.Content content, Long storyboardPrice, Long shootPrice) {
        Film film = content.film();
        if (film.scriptState() == Film.ScriptState.WRITING) {
            return new FilmSituation(Status.DRAFTING, Move.WRITE, null, List.of(), storyboardPrice, shootPrice);
        }
        if (film.scriptState() == Film.ScriptState.FAILED) {
            return new FilmSituation(Status.FAILED, Move.REST, null, List.of(new Offer(Action.RESUME, 0L)),
                    storyboardPrice, shootPrice);
        }
        boolean shoot = film.shootStartedAt() != null;
        List<Item> items = shoot ? shootItems(content) : storyboardItems(content);
        Long price = shoot ? shootPrice : storyboardPrice;
        boolean clipsMade = shoot && items.stream().filter(item -> item.kind() == FilmTake.Kind.CLIP)
                .allMatch(item -> state(content, item) == ItemState.DONE);
        Status working = !shoot ? Status.DRAFTING : clipsMade ? Status.FINISHING : Status.SHOOTING;
        Status stopped = clipsMade ? Status.FAILED : Status.STORYBOARD;
        Status status;
        Move move = Move.REST;
        Item next = null;
        Offer offer = null;
        if (content.takes().stream().anyMatch(FilmSituation::open)) {
            status = working;
            move = Move.WAIT;
        } else if (items.stream().anyMatch(item -> state(content, item) == ItemState.FAILED)) {
            status = stopped;
            offer = new Offer(Action.RESUME, price);
        } else {
            next = items.stream().filter(item -> state(content, item) == ItemState.PENDING).findFirst().orElse(null);
            if (next == null) {
                status = shoot ? Status.DONE : Status.STORYBOARD;
                offer = shoot ? null : new Offer(Action.SHOOT, shootPrice);
            } else if (covered(content, shoot, price)) {
                status = working;
                move = Move.START;
            } else {
                status = stopped;
                offer = new Offer(shoot ? Action.RESUME : Action.STORYBOARD, price);
            }
        }
        return new FilmSituation(status, move, move == Move.START ? next : null,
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
