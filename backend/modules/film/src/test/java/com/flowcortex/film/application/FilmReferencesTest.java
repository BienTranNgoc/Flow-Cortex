package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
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
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FilmReferences references = new FilmReferences(store, media, events);

    private UUID upload(int bytes) {
        UUID id = UUID.randomUUID();
        when(media.inspectRunImage(OWNER, id)).thenReturn(
                new CheckedUploadImage("image/jpeg", new byte[bytes], "f"));
        return id;
    }

    private static FilmStart start(List<UUID> pictures, FilmStart.RealPeople answer) {
        return new FilmStart("k", "Story", null, null, null, null, null, null, pictures, answer);
    }

    private static FilmStart nobodyReal(List<UUID> pictures) {
        return start(pictures, new FilmStart.RealPeople(false, null, null, null));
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

        FilmReferences.Copies copies = references.copy(OWNER, start(List.of(first, second),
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
