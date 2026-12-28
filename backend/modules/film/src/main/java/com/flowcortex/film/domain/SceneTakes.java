package com.flowcortex.film.domain;

import com.flowcortex.film.domain.FilmSituation.Item;
import com.flowcortex.film.domain.FilmSituation.ItemState;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The clips a scene has once every scene was shot: which one is in use, what the next one opens on, and when another
 * one may be shot or an earlier one put back.
 */
public final class SceneTakes {

    private static final Comparator<FilmTake> BY_NUMBER = Comparator.comparingInt(FilmTake::tryNumber);

    private SceneTakes() {
    }

    /**
     * The try in use of one item's tries: the newest made one asked for after the owner's choice, else the chosen
     * one, else the newest made one. The number of a try decides, never when it ended, so nothing has to be stored
     * when a clip is ready and every server reads the same.
     */
    static Optional<FilmTake> inUse(List<FilmTake> tries) {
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
     * The picture a made clip opened on. One without a record opened on its scene's newest picture: the picture of a
     * shot scene was never drawn again.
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
        return FilmSituation.result(content, clip)
                .flatMap(used -> openedOn(content, used))
                .or(() -> FilmSituation.result(content, picture(clip.id())))
                .map(FilmTake::id).stream().toList();
    }

    /**
     * Whether more clips can be made at all: the film was put together once, or it stopped on the way there with
     * every scene shot. Before that a scene is shot again only when its clip failed.
     */
    public static boolean begun(Film.Content content) {
        return FilmSituation.finished(content) || content.film().shootStartedAt() != null
                && content.scenes().stream().allMatch(scene -> !made(content, scene.id()).isEmpty())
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
