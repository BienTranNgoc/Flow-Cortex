package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.ScriptAnswers;
import com.flowcortex.film.domain.ScriptCheck;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FilmDraftingTest {

    private static final UUID ID = UUID.randomUUID();

    private final FilmStore store = mock(FilmStore.class);
    private final ScriptWriter writer = mock(ScriptWriter.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final FilmDrafting drafting = new FilmDrafting(store, writer, new FilmProperties(true,
            "nano-banana-2-lite", "clip", "720p", "voice", ScriptAnswers.voices(), 3, 4, 2, 2, 20),
            FilmMusicTest.set(FilmMusicTest.entry("calm-a", "calm")), media, Clock.systemUTC());
    private final Film film = mock(Film.class);

    @BeforeEach
    void film() {
        when(film.input()).thenReturn(new Film.Input("Story", "", null, null));
        when(film.style()).thenReturn("3d");
        when(store.find(ID)).thenReturn(Optional.of(film));
        when(writer.worstCase()).thenReturn(Duration.ofMinutes(20));
    }

    private void claimed(int attempt) {
        when(store.claimWriting(eq(ID), any(), any(), any())).thenReturn(OptionalInt.of(attempt));
    }

    @Test
    void anUnexpectedErrorGivesTheClaimBack() {
        claimed(1);
        when(writer.write(any(), any(), any())).thenThrow(new IllegalStateException("broken"));

        assertThatThrownBy(() -> drafting.write(ID)).isInstanceOf(IllegalStateException.class);

        verify(store).releaseWriting(eq(ID), any(), eq(false), any());
        verify(store, never()).failScript(any(), any(), any(), any());
    }

    @Test
    void theThirdAttemptThatBreaksFailsTheFilmAndALaterOneAsksNoModel() {
        claimed(3);
        when(writer.write(any(), any(), any())).thenThrow(new IllegalStateException("broken"));
        assertThatThrownBy(() -> drafting.write(ID)).isInstanceOf(IllegalStateException.class);
        verify(store).failScript(eq(ID), any(), eq("writer_busy"), any());

        claimed(4);
        when(store.failScript(eq(ID), any(), any(), any())).thenReturn(true);
        assertThat(drafting.write(ID)).isEqualTo(FilmDrafting.Result.FAILED);
        verify(writer, times(1)).write(any(), any(), any());
    }

    @Test
    void aStoppingServerGivesBackTheClaimsItHolds() {
        claimed(1);
        when(writer.write(any(), any(), any())).thenAnswer(call -> {
            drafting.releaseAll();
            return new ScriptWriter.Outcome.Broken(List.of("late"));
        });

        drafting.write(ID);

        verify(store).releaseWriting(eq(ID), any(), eq(true), any());
    }

    @Test
    void aServerThatDoesNotGetTheClaimAsksNoModel() {
        when(store.claimWriting(eq(ID), any(), any(), any())).thenReturn(OptionalInt.empty());

        assertThat(drafting.write(ID)).isEqualTo(FilmDrafting.Result.SKIPPED);

        verify(writer, never()).write(any(), any(), any());
    }

    @Test
    void anAcceptedScriptIsSavedUnderTheClaim() {
        claimed(1);
        when(writer.write(any(), any(), any())).thenReturn(new ScriptWriter.Outcome.Written(
                ScriptCheck.check(ScriptAnswers.accepted().toString()).script()));
        when(store.saveStoryboard(eq(ID), any(), any(), any(), any())).thenReturn(true);

        assertThat(drafting.write(ID)).isEqualTo(FilmDrafting.Result.WRITTEN);
        // A film of the first recipe gets no music.
        verify(store).saveStoryboard(eq(ID), any(), any(), isNull(), any());

        when(film.captioned()).thenReturn(true);
        when(media.hasStockSound("content/film-music/calm-a.mp3")).thenReturn(true);
        drafting.write(ID);
        verify(store).saveStoryboard(eq(ID), any(), any(), eq("calm-a"), any());
    }

    @Test
    void aTrackWithoutItsFileIsNotPromisedAndAStoreThatCannotBeAskedLosesNoScript() {
        claimed(1);
        when(writer.write(any(), any(), any())).thenReturn(new ScriptWriter.Outcome.Written(
                ScriptCheck.check(ScriptAnswers.accepted().toString()).script()));
        when(store.saveStoryboard(eq(ID), any(), any(), any(), any())).thenReturn(true);
        when(film.captioned()).thenReturn(true);
        when(media.hasStockSound("content/film-music/calm-a.mp3")).thenReturn(false)
                .thenThrow(new IllegalStateException("unreachable"));

        drafting.write(ID);
        verify(store).saveStoryboard(eq(ID), any(), any(), isNull(), any());

        assertThat(drafting.write(ID)).isEqualTo(FilmDrafting.Result.WRITTEN);
        verify(store).saveStoryboard(eq(ID), any(), any(), eq("calm-a"), any());
    }

    @Test
    void aBrokenScriptFailsTheFilm() {
        claimed(1);
        when(writer.write(any(), any(), any())).thenReturn(new ScriptWriter.Outcome.Broken(List.of("rule")));
        when(store.failScript(eq(ID), any(), any(), any())).thenReturn(true);

        assertThat(drafting.write(ID)).isEqualTo(FilmDrafting.Result.FAILED);

        verify(store).failScript(eq(ID), any(), eq("script_rejected"), any());
    }

    @Test
    void aFilmThatIsGoneIsSkipped() {
        assertThat(drafting.write(UUID.randomUUID())).isEqualTo(FilmDrafting.Result.SKIPPED);

        verifyNoInteractions(writer);
    }
}
