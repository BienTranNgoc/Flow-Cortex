package com.flowcortex.film.application;

import com.flowcortex.film.domain.FilmSituation;
import com.flowcortex.film.domain.LineCheck;
import com.flowcortex.film.domain.LineTrack;
import com.flowcortex.film.domain.SceneCheck;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A film as its page reads it, computed on each read and stored nowhere.
 *
 * @param failureCode why the script, or the item that stopped the film, failed
 * @param seconds     the planned length
 * @param shootClipCredits the part of {@code shootCredits} for the clips not made yet
 * @param shootFinishCredits the rest of it, for the voice track and the join not made yet
 * @param ceilingCredits what the storyboard may cost, {@code null} when the owner agreed to no price
 * @param spentCredits what the made and failed tries have cost so far
 * @param film        the finished film, also while a newer one is put together
 * @param waitingForTurn nothing of the film is under way because other films have the places
 * @param music       the mood of the film's music, {@code own} for the member's own, {@code null} when it gets none
 * @param musicUrl    where that music plays from, {@code null} without music or when no link can be made
 * @param rebuild     set while the finished film no longer matches its lines and clips
 * @param choosable   whether another made clip of a scene can be put in use now
 * @param checkable   how many clips a press for a check would have looked at, for nothing
 */
@Schema(name = "Film")
public record FilmView(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        String title,
        @Schema(requiredMode = RequiredMode.REQUIRED) FilmSituation.Status status,
        String failureCode,
        @Schema(requiredMode = RequiredMode.REQUIRED) String style,
        @Schema(requiredMode = RequiredMode.REQUIRED) String frame,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<String> leftOut,
        @Schema(requiredMode = RequiredMode.REQUIRED) int seconds,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Entry> characters,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Entry> places,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Scene> scenes,
        @Schema(requiredMode = RequiredMode.REQUIRED) Progress progress,
        Long storyboardCredits,
        Long shootCredits,
        Long shootClipCredits,
        Long shootFinishCredits,
        Long ceilingCredits,
        @Schema(requiredMode = RequiredMode.REQUIRED) long spentCredits,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Offer> offers,
        Finished film,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean waitingForTurn,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Voice> voices,
        String music,
        String musicUrl,
        Rebuild rebuild,
        @Schema(requiredMode = RequiredMode.REQUIRED) boolean choosable,
        @Schema(requiredMode = RequiredMode.REQUIRED) int checkable) {

    /** A voice a speaker can be given; {@code gender} is {@code female} or {@code male}. */
    @Schema(name = "FilmVoice")
    public record Voice(
            @Schema(requiredMode = RequiredMode.REQUIRED) String id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String gender) {
    }

    /**
     * A character or a place with its picture.
     *
     * @param lookCredits in a finished film the price of another look: its picture and a preview for every scene that
     *                    shows it; {@code null} when not offered
     */
    @Schema(name = "FilmEntry")
    public record Entry(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) String name,
            @Schema(requiredMode = RequiredMode.REQUIRED) Item picture,
            Long lookCredits) {
    }

    /**
     * A thing to be made: its state and, once made, the address of its file.
     *
     * @param failureCode  why the item failed; on an item that is done, why its newest try failed
     * @param retryCredits the price of making this item again on its own, a clip, a sheet, a place, a scene picture or
     *                     a line's sound, {@code null} when not offered
     * @param heardAt      when a clip under way was last heard from, or a silent one was given up
     * @param tries        the number of the newest try, 0 when never tried; a change of the item names it
     * @param note         the change asked of a sheet, a place or a scene picture, or the direction of a clip, or
     *                     {@code null}
     * @param behind       a scene picture drawn from another sheet or place picture than the one in use now
     * @param allScenes    the change asked of all scenes that this scene picture carries, or {@code null}
     */
    @Schema(name = "FilmItem")
    public record Item(
            @Schema(requiredMode = RequiredMode.REQUIRED) FilmSituation.ItemState state,
            String url,
            String failureCode,
            Long retryCredits,
            Instant heardAt,
            @Schema(requiredMode = RequiredMode.REQUIRED) int tries,
            String note,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean behind,
            String allScenes) {
    }

    /**
     * A made clip of a scene.
     *
     * @param number counts the made clips of the scene from 1, without the failed ones
     * @param note   the direction it was shot with, or {@code null}
     * @param pictureUrl the picture it opened on
     * @param change the change that picture was drawn with after the shoot, or {@code null}
     * @param check  what was seen in the clip, {@code null} when its owner never asked
     */
    @Schema(name = "FilmTake")
    public record Take(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) int number,
            String url,
            String note,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean inUse,
            String pictureUrl,
            String change,
            Check check) {
    }

    /**
     * What a model saw in four frames of a clip. It may be wrong, so the clip stays in use whatever it says.
     *
     * @param findings  what may be wrong, empty but for a {@code PROBLEM}
     * @param direction what the scene can be shot again with, exactly as a press would send it; {@code null} when that
     *                  is not offered or no sentence helps
     */
    @Schema(name = "FilmSceneCheck")
    public record Check(
            @Schema(requiredMode = RequiredMode.REQUIRED) SceneCheck.State state,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<SceneCheck.Finding> findings,
            String direction) {
    }

    /**
     * A change tried on the picture of a shot scene.
     *
     * @param id      what a clip is shot from; {@code null} while none is drawn
     * @param drawing its picture; while another one is drawn, and after that one failed, the earlier one is shown. Its
     *                {@code note} is the change of the one drawn or, while there is none, of the one that failed
     * @param failedChange the change that failed last, while {@code drawing} has a failure
     */
    @Schema(name = "FilmPreview")
    public record Preview(
            UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) Item drawing,
            String failedChange) {
    }

    /**
     * {@code picture} is that of the clip in use, once there is one; {@code takes} are the made clips, oldest first;
     * {@code preview} is {@code null} when no change is tried, and {@code changeCredits}, the price of trying one, when
     * that is not offered; {@code newLooks} are the characters and the place whose look in use the picture of a shot
     * scene does not show yet: a preview takes them along; {@code lineFit} is {@code null} until every line of the
     * scene has its sound; {@code cardText} is set for a card alone, whose {@code clip} is done and has no address,
     * and {@code cardTextOpen} says whether it can be changed now.
     */
    @Schema(name = "FilmScene")
    public record Scene(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = RequiredMode.REQUIRED) int position,
            @Schema(requiredMode = RequiredMode.REQUIRED) int seconds,
            @Schema(requiredMode = RequiredMode.REQUIRED) String summary,
            @Schema(requiredMode = RequiredMode.REQUIRED) String timeOfDay,
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID placeId,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<UUID> characterIds,
            @Schema(requiredMode = RequiredMode.REQUIRED) Item picture,
            @Schema(requiredMode = RequiredMode.REQUIRED) Item clip,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Take> takes,
            Preview preview,
            Long changeCredits,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<UUID> newLooks,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Line> lines,
            LineTrack.Fit lineFit,
            String cardText,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean cardTextOpen) {
    }

    /**
     * {@code speakerId} is {@code null} for the narrator.
     *
     * @param check whether the voice says the words, as heard in the sound in use; {@code null} without a sound, while
     *              another one is made and for a sound that is not heard at all. Nothing waits for it
     */
    @Schema(name = "FilmLine")
    public record Line(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
            UUID speakerId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String voice,
            @Schema(requiredMode = RequiredMode.REQUIRED) String words,
            @Schema(requiredMode = RequiredMode.REQUIRED) Item sound,
            Integer durationMs,
            LineCheck.State check) {
    }

    @Schema(name = "FilmProgress")
    public record Progress(
            @Schema(requiredMode = RequiredMode.REQUIRED) int storyboardDone,
            @Schema(requiredMode = RequiredMode.REQUIRED) int storyboardTotal,
            @Schema(requiredMode = RequiredMode.REQUIRED) int clipsDone,
            @Schema(requiredMode = RequiredMode.REQUIRED) int clipsTotal) {
    }

    /** A press the owner has, to be sent back with these credits. */
    @Schema(name = "FilmOffer")
    public record Offer(
            @Schema(requiredMode = RequiredMode.REQUIRED) FilmSituation.Action action,
            Long credits) {
    }

    /**
     * Putting the finished film together again; it is offered once nothing is being made.
     *
     * @param credits     the price of the steps that no longer match, {@code null} when unknown
     * @param after       how often the steps were tried so far; the press names it
     * @param failureCode why the last rebuild stopped, or {@code null}
     */
    @Schema(name = "FilmRebuild")
    public record Rebuild(
            Long credits,
            @Schema(requiredMode = RequiredMode.REQUIRED) int after,
            String failureCode) {
    }

    /** {@code downloadUrl} saves an MP4 named after the film. */
    @Schema(name = "FilmFinished")
    public record Finished(
            @Schema(requiredMode = RequiredMode.REQUIRED) String playUrl,
            String downloadUrl,
            Integer durationMs) {
    }
}
