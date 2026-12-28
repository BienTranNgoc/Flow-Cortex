package com.flowcortex.film.domain;

import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.ItemState;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The clips a scene has once every scene was shot: which one is in use, what the next one opens on, when another one
 * may be shot or an earlier one put back, and the change tried on the scene's picture before that.
 */
public final class SceneTakes {

    private static final Comparator<FilmTake> BY_NUMBER = Comparator.comparingInt(FilmTake::tryNumber);

    private SceneTakes() {
    }

    /**
     * The try in use of one item's tries: the newest made one asked for after the owner's choice, else the chosen
     * one, else the newest made one. The number of a try decides, never when it ended, so nothing has to be stored
     * when a clip is ready and every server reads the same. A preview is never in use.
     */
    static Optional<FilmTake> inUse(List<FilmTake> all) {
        List<FilmTake> tries = all.stream().filter(take -> !take.preview()).toList();
        Optional<FilmTake> chosen = tries.stream()
                .filter(take -> succeeded(take) && take.chosenOver() != null)
                .max(BY_NUMBER);
        int over = chosen.map(FilmTake::chosenOver).orElse(0);
        return tries.stream()
                .filter(take -> succeeded(take) && take.tryNumber() > over)
                .max(BY_NUMBER)
                .or(() -> chosen);
    }

    /** The made clips of a scene, oldest first. */
    public static List<FilmTake> made(Film.Content content, UUID sceneId) {
        return FilmSituation.tries(content, clip(sceneId)).stream()
                .filter(SceneTakes::succeeded)
                .sorted(BY_NUMBER)
                .toList();
    }

    private static boolean succeeded(FilmTake take) {
        return take.status() == FilmTake.Status.SUCCEEDED;
    }

    /**
     * The picture a made clip opened on. One without a record opened on its scene's newest picture that is no preview:
     * after the shoot nothing else was drawn.
     */
    public static Optional<FilmTake> openedOn(Film.Content content, FilmTake clip) {
        Item picture = picture(clip.itemId());
        List<UUID> recorded = clip.madeWith() == null || clip.madeWith().sources() == null ? List.of()
                : clip.madeWith().sources();
        return FilmSituation.tries(content, picture).stream()
                .filter(take -> recorded.contains(take.id()))
                .findFirst().or(() -> FilmSituation.result(content, picture));
    }

    /**
     * What the next clip of a scene is made from: the picture the press named, else that of the clip in use, else the
     * scene's picture. Never the one a failed try was made with: it may have been drawn again since.
     */
    static List<UUID> toOpenOn(Film.Content content, Item clip) {
        List<UUID> named = FilmSituation.newest(content, clip)
                .map(FilmTake::asked)
                .map(FilmTake.With::sources)
                .orElse(null);
        if (named != null) {
            return named;
        }
        return shown(content, clip.id()).map(FilmTake::id).stream().toList();
    }

    /** The picture a scene is shown with: the one its clip in use opened on, else the scene's own. */
    public static Optional<FilmTake> shown(Film.Content content, UUID sceneId) {
        return FilmSituation.result(content, clip(sceneId))
                .flatMap(used -> openedOn(content, used))
                .or(() -> FilmSituation.result(content, picture(sceneId)));
    }

    /** The change tried last on the picture of a scene, until a made clip was shot from it. */
    public static Optional<FilmTake> preview(Film.Content content, UUID sceneId) {
        return FilmSituation.tries(content, picture(sceneId)).stream()
                .filter(take -> succeeded(take) && take.preview())
                .max(BY_NUMBER)
                .filter(tried -> made(content, sceneId).stream()
                        .noneMatch(clip -> clip.madeWith() != null && clip.madeWith().sources() != null
                                && clip.madeWith().sources().contains(tried.id())));
    }

    /** Whether a preview of the scene is being drawn or waits to be. */
    public static boolean drawing(Film.Content content, UUID sceneId) {
        return FilmSituation.newest(content, picture(sceneId))
                .filter(take -> take.again() ? FilmTake.previews(take.asked())
                        : FilmSituation.open(take) && take.preview())
                .isPresent();
    }

    /**
     * What a preview is drawn from: the picture the scene is shown with, then each sheet or place in use that this
     * picture was not drawn from.
     */
    static List<UUID> toDrawOn(Film.Content content, Item picture) {
        return Stream.concat(shown(content, picture.id()).stream(), unseen(content, picture.id()).stream())
                .map(FilmTake::id)
                .toList();
    }

    /** The sheets and places in use that the picture a scene is shown with was not drawn from. */
    public static List<FilmTake> unseen(Film.Content content, UUID sceneId) {
        return shown(content, sceneId).stream()
                .flatMap(shown -> FilmSituation.sources(content, picture(sceneId)).stream()
                        .flatMap(source -> FilmSituation.result(content, source).stream())
                        .filter(source -> !FilmSituation.drawnFrom(content, shown, source)))
                .toList();
    }

    /**
     * The try of a character or place that a finished film plays: the newest one a picture of its scenes was drawn
     * from, else the one in use. A look that was only tried is not played.
     */
    public static Optional<FilmTake> played(Film.Content content, Item subject) {
        List<FilmTake> pictures = FilmSituation.showing(content, subject).stream()
                .flatMap(picture -> shown(content, picture.id()).stream())
                .toList();
        return seenIn(content, pictures, subject);
    }

    /** The newest try of a character or place that one of these pictures was drawn from, else the one in use. */
    public static Optional<FilmTake> seenIn(Film.Content content, List<FilmTake> pictures, Item subject) {
        return FilmSituation.tries(content, subject).stream()
                .filter(take -> succeeded(take) && pictures.stream()
                        .anyMatch(picture -> FilmSituation.drawnFrom(content, picture, take)))
                .max(BY_NUMBER)
                .or(() -> FilmSituation.result(content, subject));
    }

    /** The changes asked of a scene picture and of those it was drawn on, the oldest first. */
    public static List<String> changes(Film.Content content, FilmTake picture) {
        Stream<String> own = picture.madeWith() == null ? Stream.of()
                : Stream.of(picture.madeWith().note(), picture.madeWith().all()).filter(Objects::nonNull);
        return Stream.concat(FilmSituation.drawnOn(content, picture)
                .flatMap(earlier -> changes(content, earlier).stream()), own).toList();
    }

    /** The scene pictures that another look of a character or place of a finished film is tried on: those of no card. */
    public static List<Item> lookPictures(Film.Content content, Item subject) {
        return FilmSituation.showing(content, subject).stream()
                .filter(picture -> content.castScenes().stream().anyMatch(scene -> scene.id().equals(picture.id())))
                .toList();
    }

    /** False for a place that only cards show: its new picture could reach no part of a finished film. */
    public static boolean lookable(Film.Content content, Item subject) {
        return FilmSituation.showing(content, subject).isEmpty() || !lookPictures(content, subject).isEmpty();
    }

    /** Whether changes can be tried on the pictures of the film: it is finished and is not put together again. */
    public static boolean previewable(Film.Content content, Long storyboardPrice) {
        return FilmSituation.finished(content) && !FilmSituation.building(content)
                && FilmSituation.boardOpen(content, storyboardPrice);
    }

    /**
     * Whether more clips can be made at all: the film was put together once, or it stopped on the way there with
     * every scene shot. Before that a scene is shot again only when its clip failed.
     */
    public static boolean begun(Film.Content content) {
        return FilmSituation.finished(content) || content.film().shootStartedAt() != null
                && content.castScenes().stream().allMatch(scene -> !made(content, scene.id()).isEmpty())
                && FilmSituation.finishingItems(content).stream()
                        .anyMatch(step -> FilmSituation.state(content, step) == ItemState.FAILED);
    }

    /**
     * Whether another clip can be put in use: not while a step of the finishing is made or waits, which would be paid
     * for a film that is out of date when it is ready.
     */
    public static boolean choosable(Film.Content content, Long shootPrice) {
        return begun(content) && !FilmSituation.building(content)
                // Of a film not finished yet a step may also be about to start for the first time.
                && (FilmSituation.finished(content)
                        || shootPrice != null && !FilmSituation.finishingNext(content, shootPrice));
    }

    /**
     * Whether scenes can be shot again. A film that stopped before it was finished must have stopped on a failure of
     * one step alone, with what is left still within the total agreed to.
     */
    public static boolean open(Film.Content content, Long shootPrice) {
        return choosable(content, shootPrice)
                && (FilmSituation.finished(content)
                        || !FilmSituation.stopped(content, FilmSituation.shootItems(content))
                                && FilmSituation.covered(content, true, shootPrice));
    }

    /** Whether the scene's clip, or the picture it would open on, is being made or waits to be. */
    public static boolean changing(Film.Content content, UUID sceneId) {
        return FilmSituation.changing(content, clip(sceneId)) || FilmSituation.changing(content, picture(sceneId));
    }

    private static Item clip(UUID sceneId) {
        return new Item(FilmTake.Kind.CLIP, sceneId);
    }

    private static Item picture(UUID sceneId) {
        return new Item(FilmTake.Kind.PICTURE, sceneId);
    }
}
