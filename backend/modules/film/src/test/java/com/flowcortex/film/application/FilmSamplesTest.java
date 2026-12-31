package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.AssetFileLink;
import com.flowcortex.media.api.AssetFiles;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.SystemRuns;
import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class FilmSamplesTest {

    private final FilmStore store = mock(FilmStore.class);
    private final Clock clock = mock(Clock.class);
    private final FilmSamples samples = new FilmSamples(mock(FilmService.class), store, mock(FilmViews.class), clock);

    /** A film of the first recipe with its two clips, voice track and cut made. */
    private static Films finished() {
        Films film = new Films().storyboard();
        film.shootAgreed = 500L;
        film.done(FilmTake.Kind.CLIP, film.first.id());
        film.done(FilmTake.Kind.CLIP, film.second.id());
        film.done(FilmTake.Kind.TRACK, film.id);
        film.done(FilmTake.Kind.CUT, film.id);
        return film;
    }

    @Test
    void onlyAFinishedFilmIsShownUnderItsMarkedName() {
        Films done = finished();
        Films board = new Films().storyboard();
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.readSamples(anyInt())).thenReturn(List.of(new FilmStore.Sample("Marked", done.content()),
                new FilmStore.Sample("Half", board.content())));
        when(store.readSample(board.id)).thenReturn(Optional.of(new FilmStore.Sample("Half", board.content())));

        assertThat(samples.list()).extracting(FilmSamples.Card::name).containsExactly("Marked");
        assertThatThrownBy(() -> samples.get(board.id)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aSampleShowsTheStoryStyleFrameCastScenesAndFilmItsMakerSees() {
        Films film = finished();
        film.style = "folk";
        film.frame = "9:16";
        AssetFiles files = mock(AssetFiles.class);
        when(files.serves("media")).thenReturn(true);
        // The address is that of the file: equal addresses are the same picture or film.
        when(files.signForDay(any(), any(), any(), any(), any())).thenAnswer(call -> new AssetFileLink(
                call.getArgument(1), Films.NOW.plus(Duration.ofMinutes(15))));
        FilmPrices prices = mock(FilmPrices.class);
        when(prices.shoot(any(), anyBoolean())).thenReturn(new FilmPrices.ShootPrice(0L, 0L));
        FilmProperties properties = new FilmProperties(true, "nano-banana-2-lite", "clip", "720p", "voice",
                List.of(), 3, 4, 2, 2, 20, true, 100);
        FilmViews views = new FilmViews(files, prices, mock(SystemRuns.class), properties, FilmMusicTest.set(),
                mock(MediaJobs.class), "media", Clock.fixed(Films.NOW, ZoneOffset.UTC));
        when(store.readSample(film.id))
                .thenReturn(Optional.of(new FilmStore.Sample("Marked", film.content())));

        FilmSamples.Sample shown = new FilmSamples(mock(FilmService.class), store, views, clock).get(film.id);

        FilmView maker = views.of(film.content());
        assertThat(shown.story()).isEqualTo(film.content().film().input().story()).isEqualTo("s");
        assertThat(shown.style()).isEqualTo("folk");
        assertThat(shown.frame()).isEqualTo("9:16");
        assertThat(shown.characters()).isEqualTo(sampled(maker.characters())).hasSize(1);
        assertThat(shown.places()).isEqualTo(sampled(maker.places())).hasSize(1);
        assertThat(shown.scenes()).containsExactly(
                new FilmSamples.Scene(1, 5, "summary", maker.scenes().getFirst().picture().url(),
                        List.of(new FilmSamples.Line("Na", "Dạ."))),
                new FilmSamples.Scene(2, 6, "summary", maker.scenes().getLast().picture().url(),
                        List.of(new FilmSamples.Line(null, "Trời tối."))));
        assertThat(shown.film().playUrl()).isEqualTo(maker.film().playUrl()).isNotNull();
    }

    private static List<FilmSamples.Entry> sampled(List<FilmView.Entry> entries) {
        return entries.stream()
                .map(it -> new FilmSamples.Entry(it.id(), it.name(), it.picture().url())).toList();
    }

    @Test
    void aSampleStaysVisibleWhileItsOwnerChangesALineOrPutsItTogetherAgain() {
        Films film = finished();
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.readSample(film.id))
                .thenAnswer(call -> Optional.of(new FilmStore.Sample("Marked", film.content())));

        film.wished(FilmTake.Kind.LINE, film.line.id());
        assertThat(samples.get(film.id).name()).isEqualTo("Marked");
        film.readAgain(film.line);
        assertThat(samples.get(film.id).name()).isEqualTo("Marked");
        film.take(FilmTake.Kind.TRACK, film.id, 2, FilmTake.Status.RUNNING, null, null);
        assertThat(samples.get(film.id).name()).isEqualTo("Marked");
    }

    @Test
    void aSamplePlaysTheFilmItWasMarkedWithWhileItsOwnerShootsAgainAndTellsNothingOfTheTakes() {
        Films film = finished();
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.readSample(film.id))
                .thenAnswer(call -> Optional.of(new FilmStore.Sample("Marked", film.content())));
        FilmSamples.Sample before = samples.get(film.id);

        film.wished(FilmTake.Kind.CLIP, film.first.id());
        assertThat(samples.get(film.id)).isEqualTo(before);
        film.with(film.shotAgain(film.first), new FilmTake.With(null, null, "slowly"), false, null);

        assertThat(samples.get(film.id)).isEqualTo(before);
        film.preview(film.first, "a red coat");
        assertThat(samples.get(film.id)).isEqualTo(before);
        assertThat(samples.get(film.id).toString()).doesNotContain("red coat");
        assertThat(Stream.of(FilmSamples.Scene.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("position", "seconds", "summary", "pictureUrl", "lines");
    }

    @Test
    void aSampleTellsNothingOfWhatWasHeardInItsLines() {
        Films film = finished();
        when(store.readSample(film.id))
                .thenAnswer(call -> Optional.of(new FilmStore.Sample("Marked", film.content())));
        FilmSamples.Sample before = samples.get(film.id);

        film.heardAs(film.line, "nghe nhầm rồi");

        assertThat(samples.get(film.id)).isEqualTo(before);
        assertThat(Stream.of(FilmSamples.Line.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("speaker", "words");
    }

    @Test
    void aSampleTellsNothingOfWhatWasSeenInItsClips() {
        Films film = finished();
        when(store.readSample(film.id))
                .thenAnswer(call -> Optional.of(new FilmStore.Sample("Marked", film.content())));
        FilmSamples.Sample before = samples.get(film.id);

        film.checked(film.clip(film.first), List.of(SceneCheck.Finding.EXTRA_PEOPLE));

        assertThat(samples.get(film.id)).isEqualTo(before);
    }

    @Test
    void neitherASampleNorTheListOfFilmsHoldsALinkToMusic() {
        assertThat(Stream.of(FilmSamples.Sample.class, FilmSamples.Video.class, FilmSamples.Card.class,
                        FilmLibrary.Card.class)
                .flatMap(view -> Stream.of(view.getRecordComponents()))
                .map(RecordComponent::getName))
                .contains("name")
                .noneMatch(name -> name.startsWith("music"));
    }

    @Test
    void aSampleShowsItsCastAndPlacesAsTheyArePlayedAndNoLookOnlyTried() {
        Films film = finished();
        FilmViews views = mock(FilmViews.class);
        when(views.playedPicture(any(), any(), any())).thenReturn("played");
        when(views.shown(any(Film.Content.class), any(), any())).thenReturn("newest");
        when(store.readSample(film.id))
                .thenReturn(Optional.of(new FilmStore.Sample("Marked", film.content())));

        FilmSamples.Sample shown = new FilmSamples(mock(FilmService.class), store, views, clock).get(film.id);

        assertThat(Stream.concat(shown.characters().stream(), shown.places().stream()))
                .extracting(FilmSamples.Entry::pictureUrl).containsExactly("played", "played");
    }

    @Test
    void aFilmMadeFromPicturesOfItsOwnerIsNeverASample() {
        Films done = finished();
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.lockLive(done.id)).thenReturn(true);
        when(store.read(done.id)).thenReturn(Optional.of(done.content()));
        when(store.references(done.id)).thenReturn(List.of(new Film.Reference(UUID.randomUUID(), 1)));

        assertThatThrownBy(() -> samples.mark(UUID.randomUUID(), done.id))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("FILM_SAMPLE_OWN_PICTURES"));

        verify(store, never()).markSample(any(), any(), any(), any());
    }

    @Test
    void aFilmWithMusicOfItsOwnerIsNeverASampleEvenOnceThatMusicIsGone() {
        Films done = finished();
        done.ownMusic = UUID.randomUUID();
        done.ownMusicGone = true;
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.lockLive(done.id)).thenReturn(true);
        when(store.read(done.id)).thenReturn(Optional.of(done.content()));

        assertThatThrownBy(() -> samples.mark(UUID.randomUUID(), done.id))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        refused -> assertThat(refused.getCode()).isEqualTo("FILM_SAMPLE_OWN_MUSIC"));

        verify(store, never()).markSample(any(), any(), any(), any());
    }

    @Test
    void theListIsReadOnceInTwoMinutesAndAFailedReadIsNotKept() {
        when(clock.instant()).thenReturn(Films.NOW);
        when(store.readSamples(anyInt())).thenThrow(new IllegalStateException()).thenReturn(List.of());

        assertThatThrownBy(samples::list).isInstanceOf(IllegalStateException.class);
        samples.list();
        samples.list();
        verify(store, times(2)).readSamples(FilmSamples.READ);

        when(clock.instant()).thenReturn(Films.NOW.plus(FilmSamples.KEPT));
        samples.list();
        verify(store, times(3)).readSamples(FilmSamples.READ);
    }
}
