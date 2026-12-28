package com.flowcortex.film.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A film's own row, with the records of what belongs to it.
 *
 * @param title              {@code null} until the script is written
 * @param ceilingCredits     the highest storyboard price agreed to, or {@code null} when none was known
 * @param leftOut            what the writer left out of the story, to be told to the member
 * @param failureCode        why the script failed, or {@code null}
 * @param shootAgreedCredits {@code null} until the shoot was accepted
 * @param turnSince          since when the film waits for a place in the limit of all films, or {@code null}
 * @param musicTrack         the id of the set's track chosen for the film, or {@code null} for no music
 * @param deletedAt          when the film was moved to the Trash, or {@code null}; nothing new starts on such a film
 */
public record Film(UUID id, UUID ownerId, String title, Input input, String style, String frame, Models models,
        int recipeVersion, Long ceilingCredits, ScriptState scriptState, String narratorVoice, List<String> leftOut,
        String failureCode, Instant failedAt, Long shootAgreedCredits, Instant shootStartedAt, Instant createdAt,
        Instant updatedAt, Instant turnSince, String musicTrack, Instant deletedAt) {

    /**
     * Whether the film is finished as voice track, join, mix and captions. One that is not was started before that and
     * keeps its voice track and join.
     */
    public boolean captioned() {
        return recipeVersion >= ScriptRules.CAPTIONED_RECIPE_VERSION;
    }

    /** Where the script stands. Every later status of a film is read from its items. */
    public enum ScriptState {
        WRITING, WRITTEN, FAILED
    }

    /** What the script is written from, with the defaults filled in. The wished length may be {@code null}. */
    public record Input(String story, String note, Integer wishedSecondsMin, Integer wishedSecondsMax) {
    }

    /** The models a film was started with. A later change of the defaults does not touch it. */
    public record Models(String imageModel, String videoProfile, String videoResolution, String speechProfile) {
    }

    /** A film to store; {@code givenInput} is what the member sent, as JSON, kept apart from the filled input. */
    public record New(UUID id, UUID ownerId, String requestKey, String givenInput, Input input, String style,
            String frame, Models models, int recipeVersion, Long ceilingCredits, Instant createdAt) {
    }

    /** A character of a film; {@code voice} is {@code null} for one that never speaks. */
    public record Cast(UUID id, int position, String key, String name, String look, String voice) {
    }

    public record Place(UUID id, int position, String key, String name, String look) {
    }

    /** A scene; its opening picture and its clip are the items with this scene's id. */
    public record Scene(UUID id, int position, UUID placeId, int seconds, String timeOfDay, String summary,
            String picture, String motion, List<UUID> characterIds) {
    }

    /** A spoken line; {@code position} counts through the film and the narrator's {@code speakerId} is {@code null}. */
    public record Line(UUID id, UUID sceneId, int position, UUID speakerId, String words, String manner) {
    }

    /** A film with everything stored for it, each list in the order of the script and the tries oldest first. */
    public record Content(Film film, List<Cast> characters, List<Place> places, List<Scene> scenes, List<Line> lines,
            List<FilmTake> takes) {
    }
}
