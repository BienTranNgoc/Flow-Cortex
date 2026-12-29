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
 * @param ownMusic           the film's own copy of the member's music file, or {@code null}; a film with one never gets
 *                           a track of the set
 * @param ownMusicGone       that copy cannot be had any more, so the film has no music
 */
public record Film(UUID id, UUID ownerId, String title, Input input, String style, String frame, Models models,
        int recipeVersion, Long ceilingCredits, ScriptState scriptState, String narratorVoice, List<String> leftOut,
        String failureCode, Instant failedAt, Long shootAgreedCredits, Instant shootStartedAt, Instant createdAt,
        Instant updatedAt, Instant turnSince, String musicTrack, Instant deletedAt, UUID ownMusic,
        boolean ownMusicGone) {

    /** The member's own music to play, or {@code null} when none was given or its file is gone. */
    public UUID ownMusicToPlay() {
        return ownMusicGone ? null : ownMusic;
    }

    /**
     * The track of the product's set to play, or {@code null}. None beside the member's own music, even when that is
     * gone: a server from before own music could be given may have chosen one for such a film.
     */
    public String trackToPlay() {
        return ownMusic == null ? musicTrack : null;
    }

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

    /**
     * A picture the member gave, as the film's own copy {@code id}, numbered from 1 as the script writer sees it.
     * {@code name} is {@code null} but for a saved character, which also has a description, maybe empty.
     */
    public record Reference(UUID id, int number, String name, String description) {

        /** An uploaded picture. */
        public Reference(UUID id, int number) {
            this(id, number, null, null);
        }

        public boolean savedCharacter() {
            return name != null;
        }

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Reference[id=" + id + ", number=" + number + "]";
        }
    }

    /** What the owner confirmed at the start: the exact text shown and the film's pictures of real people. */
    public record Confirmation(String language, String text, List<UUID> pictureIds) {
    }

    /**
     * A film to store; {@code givenInput} is what the member sent, as JSON, kept apart from the filled input.
     * {@code confirmation} is {@code null} when no picture shows a real person, {@code ownMusic} when the member gave
     * no music.
     */
    public record New(UUID id, UUID ownerId, String requestKey, String givenInput, Input input, String style,
            String frame, Models models, int recipeVersion, Long ceilingCredits, Instant createdAt,
            List<Reference> references, Confirmation confirmation, UUID ownMusic) {

        /** A film from words alone. */
        public New(UUID id, UUID ownerId, String requestKey, String givenInput, Input input, String style,
                String frame, Models models, int recipeVersion, Long ceilingCredits, Instant createdAt) {
            this(id, ownerId, requestKey, givenInput, input, style, frame, models, recipeVersion, ceilingCredits,
                    createdAt, List.of(), null, null);
        }
    }

    /**
     * A character of a film; {@code voice} is {@code null} for one that never speaks, {@code referenceId} for one
     * drawn from words alone.
     */
    public record Cast(UUID id, int position, String key, String name, String look, String voice,
            UUID referenceId) {

        public Cast(UUID id, int position, String key, String name, String look, String voice) {
            this(id, position, key, name, look, voice, null);
        }
    }

    /** A place; {@code referenceId} as for {@link Cast}. */
    public record Place(UUID id, int position, String key, String name, String look, UUID referenceId) {

        public Place(UUID id, int position, String key, String name, String look) {
            this(id, position, key, name, look, null);
        }
    }

    /**
     * A scene; its opening picture and its clip are the items with this scene's id. One with a {@code cardText} is a
     * card: it shows nobody and has no clip, its picture and this text are what the film plays.
     */
    public record Scene(UUID id, int position, UUID placeId, int seconds, String timeOfDay, String summary,
            String picture, String motion, List<UUID> characterIds, String cardText) {

        /** A cast scene. */
        public Scene(UUID id, int position, UUID placeId, int seconds, String timeOfDay, String summary,
                String picture, String motion, List<UUID> characterIds) {
            this(id, position, placeId, seconds, timeOfDay, summary, picture, motion, characterIds, null);
        }

        public boolean card() {
            return cardText != null;
        }
    }

    /** A spoken line; {@code position} counts through the film and the narrator's {@code speakerId} is {@code null}. */
    public record Line(UUID id, UUID sceneId, int position, UUID speakerId, String words, String manner) {
    }

    /**
     * A film with everything stored for it, each list in the order of the script and the tries oldest first.
     *
     * @param hearings what was heard in the sounds of the lines; empty in a list of films, which tells nothing of it
     * @param checks   what was seen in the clips; empty in a list of films as well
     */
    public record Content(Film film, List<Cast> characters, List<Place> places, List<Scene> scenes, List<Line> lines,
            List<FilmTake> takes, List<LineHearing> hearings, List<SceneCheck> checks) {

        public Content(Film film, List<Cast> characters, List<Place> places, List<Scene> scenes, List<Line> lines,
                List<FilmTake> takes) {
            this(film, characters, places, scenes, lines, takes, List.of(), List.of());
        }

        /** The scenes that are shot: all but the cards. */
        public List<Scene> castScenes() {
            return scenes.stream().filter(scene -> !scene.card()).toList();
        }
    }
}
