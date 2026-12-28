package com.flowcortex.film.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/**
 * A press of start as it arrived. Everything but {@code requestKey} and {@code story} may be {@code null}.
 *
 * @param requestKey     the same key from the same owner gives the same film
 * @param ceilingCredits the highest storyboard price the member agreed to, or {@code null} when none was known
 * @param pictures       the uploads the film is drawn from, in the order they were picked
 * @param characters     the saved characters that play in it, in the order they were picked
 * @param realPeople     the answer about real people, which a start with a picture or a character needs
 * @param music          the upload of the member's own music, played instead of a track of the product's set
 */
public record FilmStart(String requestKey, String story, String note, String style, String frame,
        Integer wishedSecondsMin, Integer wishedSecondsMax, Long ceilingCredits,
        @JsonInclude(Include.NON_NULL) List<UUID> pictures, @JsonInclude(Include.NON_NULL) List<UUID> characters,
        @JsonInclude(Include.NON_NULL) RealPeople realPeople, @JsonInclude(Include.NON_NULL) UUID music) {

    /**
     * Whether a picture shows a real person. When one does: which of the start's pictures and characters, and the
     * words the member confirmed with the language they were shown in.
     */
    @Schema(name = "FilmRealPeople")
    public record RealPeople(Boolean shown, List<UUID> pictures, String confirmation, String language) {
    }

    /** A start from words alone. */
    FilmStart(String requestKey, String story, String note, String style, String frame, Integer wishedSecondsMin,
            Integer wishedSecondsMax, Long ceilingCredits) {
        this(requestKey, story, note, style, frame, wishedSecondsMin, wishedSecondsMax, ceilingCredits, null, null,
                null, null);
    }

    List<UUID> givenPictures() {
        return pictures == null ? List.of() : pictures;
    }

    List<UUID> givenCharacters() {
        return characters == null ? List.of() : characters;
    }

    /** Whether the start brings anything the film keeps a copy of. */
    boolean bringsFiles() {
        return !givenPictures().isEmpty() || !givenCharacters().isEmpty() || music != null;
    }

    /** What is kept as the member's own input: the pictures, characters, answer and music are stored apart from it. */
    FilmStart words() {
        return new FilmStart(requestKey, story, note, style, frame, wishedSecondsMin, wishedSecondsMax,
                ceilingCredits);
    }
}
