package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.api.SavedCharacters;
import com.flowcortex.entity.api.SavedCharacters.SavedCharacter;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.PeopleConsent;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class FilmReferencesTest {

    private static final UUID OWNER = UUID.randomUUID();

    private final FilmStore store = mock(FilmStore.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final SavedCharacters characters = mock(SavedCharacters.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FilmReferences references = new FilmReferences(store, media, characters, events);

    private UUID upload(int bytes) {
        UUID id = UUID.randomUUID();
        when(media.inspectRunImage(OWNER, id)).thenReturn(
                new CheckedUploadImage("image/jpeg", new byte[bytes], "f"));
        return id;
    }

    /** A saved character of the owner whose picture has this many bytes. */
    private UUID saved(String name, int bytes) {
        UUID id = UUID.randomUUID();
        when(characters.find(OWNER, id)).thenReturn(
                Optional.of(new SavedCharacter(name, "Short hair", "media", name)));
        when(media.inspectStoredImage("media", name)).thenReturn(
                new CheckedUploadImage("image/png", new byte[bytes], name));
        return id;
    }

    private static FilmStart start(List<UUID> pictures, List<UUID> characters, FilmStart.RealPeople answer) {
        return new FilmStart("k", "Story", null, null, null, null, null, null, pictures, characters, answer, null);
    }

    private static FilmStart withMusic(List<UUID> pictures, UUID music) {
        return new FilmStart("k", "Story", null, null, null, null, null, null, pictures, null,
                new FilmStart.RealPeople(false, null, null, null), music);
    }

    private static UploadRejectedException noSound() {
        return new UploadRejectedException("uploadId", new LocalizedMessage("upload.again"));
    }

    @Test
    void aMusicFileThatIsNoSoundIsRefusedBeforeAnyCopyIsMade() {
        UUID music = UUID.randomUUID();
        doThrow(noSound()).when(media).inspectRunSound(OWNER, music);

        assertThatThrownBy(() -> references.copy(OWNER, withMusic(List.of(upload(10)), music)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("FILM_MUSIC"));

        verify(media, never()).putFilmPicture(any(), any());
        verify(media, never()).copyFilmMusic(any(), any(), any());
    }

    @Test
    void theFilmGetsACopyOfTheMusicUnderAnIdOfItsOwn() {
        UUID given = UUID.randomUUID();

        UUID copy = references.copy(OWNER, withMusic(null, given)).music();

        assertThat(copy).isNotNull().isNotEqualTo(given);
        verify(media).copyFilmMusic(OWNER, given, copy);
        assertThat(references.copy(OWNER, nobodyReal(List.of(upload(10)))).music()).isNull();
    }

    @Test
    void musicIsKeptWithTheFilmAndLostWithoutFailingItAndAStoreThatFailsSaysNothing() {
        Films film = new Films();
        film.ownMusic = UUID.randomUUID();
        when(media.keepFilmPicture(film.owner, film.ownMusic)).thenReturn(true, false)
                .thenThrow(new IllegalStateException("unreachable"));

        assertThat(references.keep(film.content().film())).isTrue();
        verify(store, never()).loseOwnMusic(any());
        assertThat(references.keep(film.content().film())).isTrue();
        verify(store).loseOwnMusic(film.id);
        assertThatThrownBy(() -> references.keep(film.content().film())).isInstanceOf(IllegalStateException.class);
        verify(store).loseOwnMusic(film.id);
    }

    @Test
    void aPurgeGivesUpTheMusicTooEvenOneThatCouldNotBeRead() {
        Films film = new Films();
        film.ownMusic = UUID.randomUUID();
        film.ownMusicGone = true;
        when(store.find(film.id)).thenReturn(Optional.of(film.content().film()));

        references.releaseOncePurged(film.id);

        verify(events).publishEvent(new FilmPicturesUnused(film.id, List.of(film.ownMusic)));
    }

    private static FilmStart nobodyReal(List<UUID> pictures, UUID... characters) {
        return start(pictures, List.of(characters), new FilmStart.RealPeople(false, null, null, null));
    }

    private void assertRefusedWithoutACopy(FilmStart start, String message, Number named) {
        assertThatThrownBy(() -> references.copy(OWNER, start)).isInstanceOfSatisfying(
                UnprocessableEntityException.class, e -> {
                    assertThat(e.getDetail().code()).isEqualTo(message);
                    assertThat(e.getDetail().args()).containsExactly(named);
                });
        verify(media, never()).putFilmPicture(any(), any());
    }

    @Test
    void thePicturesAreNumberedAsGivenAndTheConfirmationNamesTheCopies() {
        UUID first = upload(10);
        UUID second = upload(20);

        FilmReferences.Copies copies = references.copy(OWNER, start(List.of(first, second), null,
                new FilmStart.RealPeople(true, List.of(second), PeopleConsent.EN.text(), "en")));

        assertThat(copies.references()).extracting(Film.Reference::number).containsExactly(1, 2);
        UUID copy = copies.references().getLast().id();
        assertThat(copies.confirmation()).isEqualTo(
                new Film.Confirmation("en", PeopleConsent.EN.text(), List.of(copy)));
        CheckedUploadImage image = media.inspectRunImage(OWNER, second);
        verify(media).putFilmPicture(copy, image);
    }

    @Test
    void aPictureOfSomebodyElseOrGoneIsNamedByItsNumberAndTheGoodOneBeforeItIsNotCopied() {
        UUID foreign = UUID.randomUUID();
        when(media.inspectRunImage(OWNER, foreign)).thenThrow(
                new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")));

        assertRefusedWithoutACopy(nobodyReal(List.of(upload(10), foreign)), "film.reference.picture", 2);
    }

    @Test
    void aSavedCharacterFollowsThePicturesWithItsWordsAndTheConfirmationNamesItsCopy() {
        UUID picture = upload(10);
        UUID linh = saved("Linh", 20);

        FilmReferences.Copies copies = references.copy(OWNER, start(List.of(picture), List.of(linh),
                new FilmStart.RealPeople(true, List.of(linh), PeopleConsent.VI.text(), "vi")));

        Film.Reference copy = copies.references().getLast();
        assertThat(copies.references()).extracting(Film.Reference::savedCharacter).containsExactly(false, true);
        assertThat(copy).extracting(Film.Reference::number, Film.Reference::name, Film.Reference::description)
                .containsExactly(2, "Linh", "Short hair");
        assertThat(copy.toString()).doesNotContain("Linh", "Short hair");
        assertThat(copies.confirmation().pictureIds()).containsExactly(copy.id());
        CheckedUploadImage image = media.inspectStoredImage("media", "Linh");
        verify(media).putFilmPicture(copy.id(), image);
    }

    @Test
    void aSavedCharacterThatIsNotTheOwnersOrHasNoUsablePictureIsNamedByItsNumberAndNothingIsCopied() {
        UUID good = saved("Linh", 10);
        UUID unreadable = saved("Mai", 10);
        when(media.inspectStoredImage("media", "Mai")).thenThrow(
                new UploadRejectedException("uploadIds", new LocalizedMessage("upload.again")));

        for (UUID refused : List.of(UUID.randomUUID(), unreadable)) {
            assertRefusedWithoutACopy(nobodyReal(List.of(upload(10)), good, refused),
                    "film.reference.character", 2);
        }
    }

    @Test
    void theLimitCountsPicturesAndSavedCharactersTogether() {
        int half = (int) (FilmReferences.MAX_BYTES / 2);

        assertRefusedWithoutACopy(nobodyReal(List.of(upload(half)), saved("Linh", half), saved("Mai", 1)),
                "film.reference.size", 12L);
    }

    @Test
    void picturesAboveTwelveMegabytesTogetherAreRefused() {
        int half = (int) (FilmReferences.MAX_BYTES / 2);
        assertThat(references.copy(OWNER, nobodyReal(List.of(upload(half), upload(half)))).references()).hasSize(2);
        clearInvocations(media);

        assertRefusedWithoutACopy(nobodyReal(List.of(upload(half), upload(half + 1))), "film.reference.size", 12L);
    }

    @Test
    void aPurgeGivesUpThePicturesAfterItsCommitAndOnlyOfAFilmThatIsGone() {
        UUID film = UUID.randomUUID();
        UUID picture = UUID.randomUUID();
        references.releaseOncePurged(film);
        verifyNoInteractions(events);
        when(store.references(film)).thenReturn(List.of(new Film.Reference(picture, 1)));

        references.releaseOncePurged(film);

        FilmPicturesUnused event = new FilmPicturesUnused(film, List.of(picture));
        verify(events).publishEvent(event);
        verifyNoInteractions(media);

        FilmPictureRelease release = new FilmPictureRelease(store, media);
        Film stillThere = mock(Film.class);
        when(store.find(film)).thenReturn(Optional.of(stillThere), Optional.empty());
        release.on(event);
        verify(media, never()).releaseFilmPicture(any());
        release.on(event);
        verify(media).releaseFilmPicture(picture);
    }
}
