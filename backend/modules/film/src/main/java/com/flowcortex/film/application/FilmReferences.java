package com.flowcortex.film.application;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.PeopleConsent;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * The pictures a film is drawn from. A film owns a checked copy of each, so nothing the member changes or deletes
 * later reaches it. A copy is written to expire, and is kept for good only once its film is stored: a start that ends
 * anywhere in between leaves nothing that stays.
 */
@Component
class FilmReferences {

    static final int MAX_PICTURES = 6;
    /** What the script writer's model is sent at once. */
    static final long MAX_BYTES = 12L * 1024 * 1024;

    /** The copies made for a film that is not stored yet, with the owner's confirmation or {@code null}. */
    record Copies(List<Film.Reference> references, Film.Confirmation confirmation) {
    }

    /** The pictures as the script writer gets them. */
    record Given(List<Film.Reference> references, List<LlmImage> images) {

        static final Given NOTHING = new Given(List.of(), List.of());
    }

    private final FilmStore store;
    private final MediaJobs media;
    private final ApplicationEventPublisher events;

    FilmReferences(FilmStore store, MediaJobs media, ApplicationEventPublisher events) {
        this.store = store;
        this.media = media;
        this.events = events;
    }

    /**
     * Refuses too many pictures and a missing or contradictory answer about real people, before any file is read. No
     * answer is never taken as no.
     */
    static void check(FilmStart start) {
        List<UUID> given = start.givenPictures();
        if (given.size() > MAX_PICTURES || given.stream().anyMatch(id -> id == null)
                || new HashSet<>(given).size() != given.size()) {
            throw refused(new LocalizedMessage("film.reference.count", MAX_PICTURES), "FILM_REFERENCE_COUNT");
        }
        if (given.isEmpty()) {
            return;
        }
        FilmStart.RealPeople answer = start.realPeople();
        List<UUID> shown = answer == null || answer.pictures() == null ? List.of() : answer.pictures();
        if (answer == null || answer.shown() == null || !answer.shown() && !shown.isEmpty()) {
            throw refused(new LocalizedMessage("film.people.answer"), "FILM_PEOPLE_ANSWER");
        }
        if (!answer.shown()) {
            return;
        }
        if (shown.isEmpty() || shown.stream().anyMatch(id -> id == null || !given.contains(id))) {
            throw refused(new LocalizedMessage("film.people.pictures"), "FILM_PEOPLE_PICTURES");
        }
        if (PeopleConsent.confirmed(answer.language(), answer.confirmation()).isEmpty()) {
            throw refused(new LocalizedMessage("film.people.confirmation"), "FILM_PEOPLE_CONFIRMATION");
        }
    }

    /**
     * Copies every picture of a checked start, all of them read before the first is written. Call it outside any
     * transaction.
     *
     * @throws UnprocessableEntityException naming the first one that is not the owner's, gone or no usable picture, or
     *                                      when they are too large together; nothing is written
     */
    Copies copy(UUID ownerId, FilmStart start) {
        List<CheckedUploadImage> images = new ArrayList<>();
        long bytes = 0;
        for (UUID upload : start.givenPictures()) {
            CheckedUploadImage image = picture(ownerId, upload, images.size() + 1);
            bytes += image.bytes().length;
            if (bytes > MAX_BYTES) {
                throw refused(new LocalizedMessage("film.reference.size", MAX_BYTES / (1024 * 1024)),
                        "FILM_REFERENCE_SIZE");
            }
            images.add(image);
        }
        List<Film.Reference> copies = new ArrayList<>();
        for (CheckedUploadImage image : images) {
            Film.Reference copy = new Film.Reference(UUID.randomUUID(), copies.size() + 1);
            media.putFilmPicture(copy.id(), image);
            copies.add(copy);
        }
        return new Copies(copies, confirmation(start, copies));
    }

    private CheckedUploadImage picture(UUID ownerId, UUID upload, int number) {
        try {
            return media.inspectRunImage(ownerId, upload);
        } catch (UploadRejectedException unusable) {
            throw refused(new LocalizedMessage("film.reference.picture", number), "FILM_REFERENCE");
        }
    }

    private static Film.Confirmation confirmation(FilmStart start, List<Film.Reference> copies) {
        FilmStart.RealPeople answer = start.realPeople();
        if (copies.isEmpty() || !answer.shown()) {
            return null;
        }
        PeopleConsent consent = PeopleConsent.confirmed(answer.language(), answer.confirmation()).orElseThrow();
        return new Film.Confirmation(consent.language(), consent.text(), answer.pictures().stream().distinct()
                .map(upload -> copies.get(start.pictures().indexOf(upload)).id())
                .toList());
    }

    /**
     * Keeps the pictures of a stored film for good; repeating it changes nothing. False when one of them is gone. A
     * store that does not answer throws.
     */
    boolean keep(Film film) {
        boolean kept = true;
        for (Film.Reference reference : store.references(film.id())) {
            kept &= media.keepFilmPicture(film.ownerId(), reference.id());
        }
        return kept;
    }

    /** The film's pictures for its script writer. */
    Given read(UUID filmId) {
        List<Film.Reference> references = store.references(filmId);
        return references.isEmpty() ? Given.NOTHING : new Given(references, references.stream()
                .map(reference -> {
                    CheckedUploadImage image = media.readFilmPicture(reference.id());
                    return new LlmImage("Picture " + reference.number(), image.mimeType(), image.bytes());
                })
                .toList());
    }

    /**
     * Gives up the film's pictures once it is deleted for good. Call it in the transaction of the purge, before the
     * film's rows go. Files of a film that turns out to be still there stay.
     */
    void releaseOncePurged(UUID filmId) {
        List<UUID> pictures = store.references(filmId).stream().map(Film.Reference::id).toList();
        if (!pictures.isEmpty()) {
            events.publishEvent(new FilmPicturesUnused(filmId, pictures));
        }
    }

    private static UnprocessableEntityException refused(LocalizedMessage message, String code) {
        return new UnprocessableEntityException(message, code);
    }
}
