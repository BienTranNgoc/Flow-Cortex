package com.flowcortex.film.application;

import com.flowcortex.entity.api.SavedCharacters;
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
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * What a member gives a film to be made from: the pictures it is drawn from, those of saved characters among them, and
 * music of their own. A film owns a checked copy of each, so nothing the member changes or deletes later reaches it. A
 * copy is written to expire, and is kept for good only once its film is stored: a start that ends anywhere in between
 * leaves nothing that stays.
 */
@Component
class FilmReferences {

    private static final Logger LOG = LoggerFactory.getLogger(FilmReferences.class);
    static final int MAX_PICTURES = 6;
    static final int MAX_CHARACTERS = 4;
    /** What the script writer's model is sent at once. */
    static final long MAX_BYTES = 12L * 1024 * 1024;

    /**
     * The copies made for a film that is not stored yet, with the owner's confirmation or {@code null}; {@code music}
     * is {@code null} when none was given.
     */
    record Copies(List<Film.Reference> references, Film.Confirmation confirmation, UUID music) {
    }

    /** The pictures as the script writer gets them. */
    record Given(List<Film.Reference> references, List<LlmImage> images) {

        static final Given NOTHING = new Given(List.of(), List.of());
    }

    /** A picture ready to be copied; {@code givenId} is the upload or the saved character it comes from. */
    private record Checked(UUID givenId, Film.Reference reference, CheckedUploadImage image) {
    }

    private final FilmStore store;
    private final MediaJobs media;
    private final SavedCharacters characters;
    private final ApplicationEventPublisher events;

    FilmReferences(FilmStore store, MediaJobs media, SavedCharacters characters, ApplicationEventPublisher events) {
        this.store = store;
        this.media = media;
        this.characters = characters;
        this.events = events;
    }

    /**
     * Refuses too many pictures or characters and a missing or contradictory answer about real people, before any file
     * is read. No answer is never taken as no.
     */
    static void check(FilmStart start) {
        List<UUID> given = Stream.concat(start.givenPictures().stream(), start.givenCharacters().stream()).toList();
        if (start.givenPictures().size() > MAX_PICTURES || start.givenCharacters().size() > MAX_CHARACTERS
                || given.stream().anyMatch(id -> id == null) || new HashSet<>(given).size() != given.size()) {
            throw refused(new LocalizedMessage("film.reference.count", MAX_PICTURES, MAX_CHARACTERS),
                    "FILM_REFERENCE_COUNT");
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
     * Copies every picture of a checked start, then that of every saved character, then the music, all of them checked
     * before the first is written. Call it outside any transaction.
     *
     * @throws UnprocessableEntityException naming the first one that is not the owner's, gone or no usable picture, or
     *                                      when they are too large together; nothing is written
     */
    Copies copy(UUID ownerId, FilmStart start) {
        List<Checked> checked = new ArrayList<>();
        long bytes = 0;
        for (UUID upload : start.givenPictures()) {
            int number = checked.size() + 1;
            Checked picture = new Checked(upload, new Film.Reference(UUID.randomUUID(), number),
                    picture(ownerId, upload, number));
            bytes = withinLimit(bytes, picture);
            checked.add(picture);
        }
        int place = 0;
        for (UUID character : start.givenCharacters()) {
            place++;
            Checked portrait = character(ownerId, character, checked.size() + 1, place);
            bytes = withinLimit(bytes, portrait);
            checked.add(portrait);
        }
        UUID music = start.music() == null ? null : UUID.randomUUID();
        if (music != null) {
            usableMusic(() -> media.inspectRunSound(ownerId, start.music()));
        }
        checked.forEach(picture -> media.putFilmPicture(picture.reference().id(), picture.image()));
        if (music != null) {
            usableMusic(() -> media.copyFilmMusic(ownerId, start.music(), music));
        }
        return new Copies(checked.stream().map(Checked::reference).toList(), confirmation(start, checked), music);
    }

    private static void usableMusic(Runnable step) {
        try {
            step.run();
        } catch (UploadRejectedException unusable) {
            throw refused(new LocalizedMessage("film.music.file"), "FILM_MUSIC");
        }
    }

    private static long withinLimit(long bytes, Checked next) {
        long together = bytes + next.image().bytes().length;
        if (together > MAX_BYTES) {
            throw refused(new LocalizedMessage("film.reference.size", MAX_BYTES / (1024 * 1024)),
                    "FILM_REFERENCE_SIZE");
        }
        return together;
    }

    private CheckedUploadImage picture(UUID ownerId, UUID upload, int number) {
        try {
            return media.inspectRunImage(ownerId, upload);
        } catch (UploadRejectedException unusable) {
            throw refused(new LocalizedMessage("film.reference.picture", number), "FILM_REFERENCE");
        }
    }

    /** {@code place} counts the saved characters alone, as the page does; the refusal never says why. */
    private Checked character(UUID ownerId, UUID id, int number, int place) {
        SavedCharacters.SavedCharacter saved = characters.find(ownerId, id)
                .orElseThrow(() -> unusableCharacter(place));
        try {
            return new Checked(id,
                    new Film.Reference(UUID.randomUUID(), number, saved.name(), saved.description()),
                    media.inspectStoredImage(saved.portraitBucket(), saved.portraitKey()));
        } catch (UploadRejectedException unusable) {
            throw unusableCharacter(place);
        }
    }

    private static UnprocessableEntityException unusableCharacter(int place) {
        return refused(new LocalizedMessage("film.reference.character", place), "FILM_REFERENCE");
    }

    private static Film.Confirmation confirmation(FilmStart start, List<Checked> checked) {
        FilmStart.RealPeople answer = start.realPeople();
        if (checked.isEmpty() || !answer.shown()) {
            return null;
        }
        PeopleConsent consent = PeopleConsent.confirmed(answer.language(), answer.confirmation()).orElseThrow();
        Map<UUID, UUID> copies = checked.stream()
                .collect(Collectors.toMap(Checked::givenId, picture -> picture.reference().id()));
        return new Film.Confirmation(consent.language(), consent.text(),
                answer.pictures().stream().distinct().map(copies::get).toList());
    }

    /**
     * Keeps the pictures and the music of a stored film for good; repeating it changes nothing. False when a picture is
     * gone; a film whose music is gone is made without. A store that does not answer throws.
     */
    boolean keep(Film film) {
        boolean kept = true;
        for (Film.Reference reference : store.references(film.id())) {
            kept &= media.keepFilmPicture(film.ownerId(), reference.id());
        }
        UUID music = film.ownMusicToPlay();
        if (music != null && !media.keepFilmPicture(film.ownerId(), music)) {
            LOG.warn("Own music of a film is gone; it is made without: film={}", film.id());
            store.loseOwnMusic(film.id());
        }
        return kept;
    }

    /** The film's pictures for its script writer. */
    Given read(UUID filmId) {
        List<Film.Reference> references = store.references(filmId);
        return references.isEmpty() ? Given.NOTHING : new Given(references, references.stream()
                .map(reference -> {
                    CheckedUploadImage image = media.readFilmPicture(reference.id());
                    return new LlmImage(label(reference), image.mimeType(), image.bytes());
                })
                .toList());
    }

    /** What the script writer knows a picture by. */
    static String label(Film.Reference reference) {
        return "Picture " + reference.number();
    }

    /**
     * Gives up the film's pictures and music once it is deleted for good. Call it in the transaction of the purge,
     * before the film's rows go. Files of a film that turns out to be still there stay.
     */
    void releaseOncePurged(UUID filmId) {
        List<UUID> copies = new ArrayList<>(store.references(filmId).stream().map(Film.Reference::id).toList());
        store.find(filmId).map(Film::ownMusic).ifPresent(copies::add);
        if (!copies.isEmpty()) {
            events.publishEvent(new FilmPicturesUnused(filmId, copies));
        }
    }

    private static UnprocessableEntityException refused(LocalizedMessage message, String code) {
        return new UnprocessableEntityException(message, code);
    }
}
