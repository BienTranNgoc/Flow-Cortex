package com.flowcortex.film.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One try at one item. An item shows its newest succeeded try and takes its state from its newest one.
 *
 * @param itemId     a character, a place, a scene (its picture or its clip), a line, or the film for each step of
 *                   its finishing
 * @param output     the stored file, only for a succeeded try
 * @param durationMs the file's length, for a sound or a video whose length is known
 * @param again      a press asked for the next try after this one
 * @param madeWith   what this try was made with, or {@code null} when nothing of it can be changed
 * @param asked      what the next try shall be made with, when a press changed it
 */
public record FilmTake(UUID id, Kind kind, UUID itemId, int tryNumber, Status status, UUID runId, String failureCode,
        String failureMessage, Output output, Integer durationMs, Long credits, Instant createdAt, Instant finishedAt,
        boolean again, With madeWith, With asked) {

    /**
     * What a try is made with: the words and voice of a line, the note of a sheet, place or scene picture, for a
     * scene picture the change asked of all scenes, and for a scene picture, a voice track, a join or a mix the tries
     * of its sources in use when it was taken. A part that does not belong to the item is {@code null}.
     */
    public record With(String words, String voice, String note, String all, List<UUID> sources) {

        public With(String words, String voice, String note) {
            this(words, voice, note, null, null);
        }
    }

    /**
     * {@code TRACK} is the voice track, {@code JOIN} the clips joined without sound, {@code MIX} the two as one film
     * and {@code CUT} the finished film. A film of the first recipe has no {@code JOIN} and {@code MIX}: its
     * {@code CUT} joins the clips under the voice track.
     */
    public enum Kind {
        CHARACTER, PLACE, PICTURE, LINE, CLIP, TRACK, JOIN, MIX, CUT;

        /** Whether the item belongs to the shoot; the others belong to the storyboard. */
        public boolean ofShoot() {
            return this == CLIP || this == TRACK || this == JOIN || this == MIX || this == CUT;
        }
    }

    /** {@code STARTING} until the run exists, {@code RUNNING} while it goes, then one of the two ends. */
    public enum Status {
        STARTING, RUNNING, SUCCEEDED, FAILED
    }

    public record Output(String bucket, String objectKey, String mime) {
    }

    /** How a try ended. */
    public record Settled(Status status, String failureCode, String failureMessage, Output output, Integer durationMs,
            Long credits) {

        public static Settled succeeded(Output output, Integer durationMs, Long credits) {
            return new Settled(Status.SUCCEEDED, null, null, output, durationMs, credits);
        }

        public static Settled failed(String code, String message, Long credits) {
            return new Settled(Status.FAILED, code, message, null, null, credits);
        }
    }
}
