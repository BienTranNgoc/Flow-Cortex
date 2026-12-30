package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.entity.api.SavedCharacters;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.PeopleConsent;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class FilmServiceTest {

    private static final UUID OWNER = UUID.randomUUID();

    private final FilmStore store = mock(FilmStore.class);
    private final ScriptWriter writer = mock(ScriptWriter.class);

    private final FilmPrices prices = mock(FilmPrices.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final FilmRunner runner = mock(FilmRunner.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final SavedCharacters characters = mock(SavedCharacters.class);

    private FilmService service(boolean enabled) {
        FilmProperties properties = new FilmProperties(enabled, "nano-banana-2-lite", "clip", "720p", "voice",
                List.of(), 3, 4, 2, 2, 20, true, 100);
        return new FilmService(store, writer, properties, prices, credits, runner,
                new FilmScripts(store, Limits.of(2, 20), Clock.systemUTC()),
                new FilmReferences(store, media, characters, mock(ApplicationEventPublisher.class)),
                Clock.systemUTC());
    }

    private static final UUID PICTURE = UUID.randomUUID();

    private static FilmStart drawnFrom(List<UUID> pictures, FilmStart.RealPeople answer) {
        return new FilmStart("key-1", "Story", null, null, null, null, null, 120L, pictures, null, answer, null);
    }

    private static FilmStart withMusic(UUID music) {
        return new FilmStart("key-1", "Story", null, null, null, null, null, 120L, null, null, null, music);
    }

    @Test
    void ownMusicIsKeptApartFromTheInputAndLeavesTheRestOfTheFilmAsItWas() {
        UUID music = UUID.randomUUID();
        when(writer.available()).thenReturn(true);
        when(store.scriptRoom(eq(OWNER), any(), eq(2), eq(20))).thenReturn(FilmStore.ScriptStart.STARTED);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.STARTED);

        service(true).start(OWNER, start("Story"));
        service(true).start(OWNER, withMusic(music));

        ArgumentCaptor<Film.New> films = ArgumentCaptor.forClass(Film.New.class);
        verify(store, times(2)).insertCounted(films.capture(), any(), eq(2), eq(20));
        Film.New plain = films.getAllValues().getFirst();
        Film.New scored = films.getAllValues().getLast();
        assertThat(plain.ownMusic()).isNull();
        assertThat(plain.givenInput()).doesNotContain("music");
        verify(media).copyFilmMusic(OWNER, music, scored.ownMusic());
        assertThat(scored.givenInput()).isEqualTo(plain.givenInput());
        assertThat(scored.input()).isEqualTo(plain.input());
    }

    @Test
    void musicAboveALimitIsNotCopied() {
        when(writer.available()).thenReturn(true);
        when(store.scriptRoom(eq(OWNER), any(), eq(2), eq(20))).thenReturn(FilmStore.ScriptStart.PER_DAY);

        assertThatThrownBy(() -> service(true).start(OWNER, withMusic(UUID.randomUUID())))
                .isInstanceOf(FilmScriptLimitException.class);

        verifyNoInteractions(media);
    }

    private static FilmStart withCharacters(List<UUID> saved, FilmStart.RealPeople answer) {
        return new FilmStart("key-1", "Story", null, null, null, null, null, 120L, null, saved, answer, null);
    }

    private static FilmStart.RealPeople yes(List<UUID> pictures, String text) {
        return new FilmStart.RealPeople(true, pictures, text, "vi");
    }

    @Test
    void picturesWithoutAnAnswerOrAConfirmationMakeNoCopyAndNoFilm() {
        when(writer.available()).thenReturn(true);
        List<UUID> one = List.of(PICTURE);
        Map<String, List<FilmStart>> refused = Map.of(
                "FILM_PEOPLE_ANSWER", List.of(drawnFrom(one, null), withCharacters(one, null),
                        drawnFrom(one, new FilmStart.RealPeople(null, null, null, null)),
                        drawnFrom(one, new FilmStart.RealPeople(false, one, null, null))),
                "FILM_PEOPLE_PICTURES", List.of(drawnFrom(one, yes(List.of(), PeopleConsent.VI.text())),
                        drawnFrom(one, yes(List.of(UUID.randomUUID()), PeopleConsent.VI.text()))),
                "FILM_PEOPLE_CONFIRMATION", List.of(drawnFrom(one, yes(one, null)),
                        drawnFrom(one, yes(one, "Tôi đồng ý.")), drawnFrom(one, yes(one, PeopleConsent.EN.text()))),
                "FILM_REFERENCE_COUNT", List.of(drawnFrom(List.of(PICTURE, PICTURE), null),
                        withCharacters(List.of(PICTURE, PICTURE), null),
                        withCharacters(Stream.generate(UUID::randomUUID).limit(5).toList(), null),
                        drawnFrom(Stream.generate(UUID::randomUUID).limit(7).toList(), null)));

        refused.forEach((code, starts) -> starts.forEach(start ->
                assertThatThrownBy(() -> service(true).start(OWNER, start)).as(code)
                        .isInstanceOfSatisfying(UnprocessableEntityException.class,
                                e -> assertThat(e.getCode()).isEqualTo(code))));

        verifyNoInteractions(media, characters, runner);
        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());
    }

    @Test
    void aSavedCharacterIsKeptApartFromTheInputAndItsNameIsNotInIt() {
        UUID linh = UUID.randomUUID();
        when(writer.available()).thenReturn(true);
        when(store.scriptRoom(eq(OWNER), any(), eq(2), eq(20))).thenReturn(FilmStore.ScriptStart.STARTED);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.STARTED);
        when(characters.find(OWNER, linh)).thenReturn(
                Optional.of(new SavedCharacters.SavedCharacter("Linh", "Short hair", "media", "key")));
        when(media.inspectStoredImage("media", "key")).thenReturn(
                new CheckedUploadImage("image/jpeg", new byte[] {1}, "f"));

        service(true).start(OWNER, start("Story"));
        service(true).start(OWNER, withCharacters(List.of(linh), new FilmStart.RealPeople(false, null, null, null)));

        ArgumentCaptor<Film.New> films = ArgumentCaptor.forClass(Film.New.class);
        verify(store, times(2)).insertCounted(films.capture(), any(), eq(2), eq(20));
        assertThat(films.getAllValues()).extracting(film -> film.references().size()).containsExactly(0, 1);
        // The very text a film without a character has.
        assertThat(films.getAllValues().getLast().givenInput())
                .isEqualTo(films.getAllValues().getFirst().givenInput());
    }

    @Test
    void aMemberWhoCannotPayGetsNoCopyOfAPicture() {
        when(writer.available()).thenReturn(true);
        when(credits.enabled()).thenReturn(true);
        when(prices.estimate(any(), any())).thenReturn(new FilmPrices.Estimate(100L, 300L, 30L));

        assertThatThrownBy(() -> service(true).start(OWNER,
                drawnFrom(List.of(PICTURE), new FilmStart.RealPeople(false, null, null, null))))
                .isInstanceOf(InsufficientCreditsException.class);

        verifyNoInteractions(media);
    }

    @Test
    void aStartKeepsThePicturesAndTheConfirmationApartFromTheInputAndASecondPressCopiesNothing() {
        when(writer.available()).thenReturn(true);
        when(store.scriptRoom(eq(OWNER), any(), eq(2), eq(20))).thenReturn(FilmStore.ScriptStart.STARTED);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.STARTED);
        when(media.inspectRunImage(OWNER, PICTURE)).thenReturn(
                new CheckedUploadImage("image/jpeg", new byte[] {1}, "f"));
        FilmStart start = drawnFrom(List.of(PICTURE), yes(List.of(PICTURE), PeopleConsent.VI.text()));

        service(true).start(OWNER, start);

        ArgumentCaptor<Film.New> film = ArgumentCaptor.forClass(Film.New.class);
        verify(store).insertCounted(film.capture(), any(), eq(2), eq(20));
        UUID copy = film.getValue().references().getFirst().id();
        assertThat(copy).isNotEqualTo(PICTURE);
        assertThat(film.getValue().confirmation())
                .isEqualTo(new Film.Confirmation("vi", PeopleConsent.VI.text(), List.of(copy)));
        assertThat(film.getValue().givenInput()).doesNotContain("pictures", "realPeople", PICTURE.toString());

        when(store.findIdByRequestKey(OWNER, "key-1")).thenReturn(Optional.of(film.getValue().id()));
        assertThat(service(true).start(OWNER, start).created()).isFalse();
        // The page asks like this for the film of a press whose pictures the member took back.
        assertThat(service(true).start(OWNER, start("")).filmId()).isEqualTo(film.getValue().id());
        verify(media, times(1)).putFilmPicture(any(), any());
    }

    @Test
    void aStartWithPicturesAboveALimitCopiesNone() {
        when(writer.available()).thenReturn(true);
        when(store.scriptRoom(eq(OWNER), any(), eq(2), eq(20))).thenReturn(FilmStore.ScriptStart.PER_DAY);

        FilmStart.RealPeople nobody = new FilmStart.RealPeople(false, null, null, null);
        for (FilmStart start : List.of(drawnFrom(List.of(PICTURE), nobody),
                withCharacters(List.of(PICTURE), nobody))) {
            assertThatThrownBy(() -> service(true).start(OWNER, start)).isInstanceOf(FilmScriptLimitException.class);
        }

        verifyNoInteractions(media, characters);
        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());
    }

    @Test
    void aStartAboveALimitIsRefusedWith429AndNoFilmIsWritten() {
        when(writer.available()).thenReturn(true);
        for (FilmStore.ScriptStart limit : List.of(FilmStore.ScriptStart.AT_ONCE, FilmStore.ScriptStart.PER_DAY)) {
            when(store.insertCounted(any(), any(), eq(2), eq(20))).thenReturn(limit);

            assertThatThrownBy(() -> service(true).start(OWNER, start("Story"))).isInstanceOfSatisfying(
                    FilmScriptLimitException.class, refused -> assertThat(refused.code())
                            .isEqualTo("FILM_SCRIPTS_" + limit.name()));
        }
        verifyNoInteractions(runner);
    }

    @Test
    void aMemberWhoCannotPayTheExpectedStoryboardGetsNoFilm() {
        when(writer.available()).thenReturn(true);
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(OWNER)).thenReturn(99L);
        when(prices.estimate(any(), any())).thenReturn(new FilmPrices.Estimate(100L, 300L, 30L));

        assertThatThrownBy(() -> service(true).start(OWNER, start("Story")))
                .isInstanceOf(InsufficientCreditsException.class);

        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());
        verifyNoInteractions(runner);
    }

    private static FilmStart start(String story) {
        return new FilmStart("key-1", story, null, null, null, null, null, 120L);
    }

    private static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void offMeansNothingIsReadOrMade() {
        assertUnavailable(() -> service(false).start(OWNER, start("Story")));
        assertUnavailable(() -> service(false).get(OWNER, UUID.randomUUID()));

        verifyNoInteractions(store, writer);
    }

    @Test
    void aFilmOfSomebodyElseIsNotFoundLikeOneThatDoesNotExist() {
        Film film = mock(Film.class);
        UUID id = UUID.randomUUID();
        when(store.read(id)).thenReturn(Optional.of(
                new Film.Content(film, List.of(), List.of(), List.of(), List.of(), List.of())));
        when(film.ownerId()).thenReturn(UUID.randomUUID());

        assertThatThrownBy(() -> service(true).get(OWNER, id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service(true).get(OWNER, UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aStartStoresWhatWasGivenTheDefaultsAndTheModels() {
        when(writer.available()).thenReturn(true);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.STARTED);

        FilmService.Started started = service(true).start(OWNER, start(" \n Story  "));

        ArgumentCaptor<Film.New> film = ArgumentCaptor.forClass(Film.New.class);
        verify(store).insertCounted(film.capture(), any(), eq(2), eq(20));
        assertThat(started).isEqualTo(new FilmService.Started(film.getValue().id(), true));
        assertThat(film.getValue().givenInput()).contains("\"style\":null");
        assertThat(film.getValue().input().note()).isEmpty();
        assertThat(film.getValue().style()).isEqualTo("3d");
        assertThat(film.getValue().frame()).isEqualTo("16:9");
        assertThat(film.getValue().models())
                .isEqualTo(new Film.Models("nano-banana-2-lite", "clip", "720p", "voice"));
        assertThat(film.getValue().input().story()).isEqualTo("Story");
        assertThat(film.getValue().references()).isEmpty();
        assertThat(film.getValue().ceilingCredits()).isEqualTo(120L);
        verify(runner).write(film.getValue().id());
    }

    @Test
    void aStartStoresTheStyleAndFrameThatWereChosen() {
        when(writer.available()).thenReturn(true);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.STARTED);

        service(true).start(OWNER, new FilmStart("key-1", "s", null, "folk", "9:16", null, null, null));

        ArgumentCaptor<Film.New> film = ArgumentCaptor.forClass(Film.New.class);
        verify(store).insertCounted(film.capture(), any(), eq(2), eq(20));
        assertThat(film.getValue().style()).isEqualTo("folk");
        assertThat(film.getValue().frame()).isEqualTo("9:16");
    }

    @Test
    void theSameKeyAnswersWithTheFirstFilmAndTheLoserOfARaceToo() {
        UUID first = UUID.randomUUID();
        when(store.findIdByRequestKey(OWNER, "key-1")).thenReturn(Optional.of(first));

        assertThat(service(true).start(OWNER, start("Story"))).isEqualTo(new FilmService.Started(first, false));
        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());

        when(store.findIdByRequestKey(OWNER, "key-1")).thenReturn(Optional.empty(), Optional.of(first));
        when(writer.available()).thenReturn(true);
        when(store.insertCounted(any(), any(), anyInt(), anyInt())).thenReturn(FilmStore.ScriptStart.SKIPPED);

        assertThat(service(true).start(OWNER, start("Story"))).isEqualTo(new FilmService.Started(first, false));
    }

    @Test
    void withoutAWriterNoFilmIsMade() {
        assertUnavailable(() -> service(true).start(OWNER, start("Story")));

        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());
    }

    @Test
    void inputOutsideTheLimitsIsRefused() {
        for (FilmStart bad : List.of(start(" "), start("a".repeat(50_000)),
                new FilmStart("key-1", "s", null, "clay", null, null, null, null),
                new FilmStart("key-1", "s", null, null, "4:5", null, null, null),
                new FilmStart(" ", "s", null, null, null, null, null, null),
                new FilmStart("key-1", "s", null, null, null, null, null, -1L))) {
            assertThatThrownBy(() -> service(true).start(OWNER, bad))
                    .isInstanceOf(UnprocessableEntityException.class);
        }
        verify(store, never()).insertCounted(any(), any(), anyInt(), anyInt());
    }

    @Test
    void aStartThatIsTooLongIsToldSoInItsOwnWords() {
        assertThatThrownBy(() -> service(true).start(OWNER, start("a".repeat(50_000))))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, refused -> {
                    assertThat(refused.getCode()).isEqualTo("FILM_INPUT_TOO_LONG");
                    assertThat(refused.getDetail().code()).isEqualTo("film.input.tooLong");
                });
    }

    @Test
    void aPictureModelThatTakesTooFewReferencesStopsTheStartup() {
        assertThatThrownBy(
                () -> new FilmProperties(true, "imagen-4", "clip", "720p", "voice", List.of(), 3, 4, 2, 2, 20, true,
                        100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(FilmProperties.REFERENCE_PICTURES)
                .as("a full cast, the place and the picture a change is tried on").isEqualTo(8);
    }
}
