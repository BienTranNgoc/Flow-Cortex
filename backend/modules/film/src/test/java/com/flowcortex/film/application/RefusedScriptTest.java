package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.ScriptAnswers;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.media.api.MediaJobs;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** A film whose script breaks the rules to the end: nothing of it is laid out and the reason is logged once. */
@ExtendWith(OutputCaptureExtension.class)
class RefusedScriptTest {

    private static final String RULE = "Scene 2: a card is never the first scene.";

    private final Films film = new Films();
    private final FilmStore store = mock(FilmStore.class);
    private final ScriptWriter writer = mock(ScriptWriter.class);
    private final FilmReferences references = mock(FilmReferences.class);
    private final FilmDrafting drafting = new FilmDrafting(store, writer, new FilmProperties(true,
            "nano-banana-2-lite", "clip", "720p", "voice", ScriptAnswers.voices(), 3, 4, 2, 2, 20, true, 100),
            FilmMusicTest.set(), mock(MediaJobs.class), references, Clock.fixed(Films.NOW, ZoneOffset.UTC));

    @Test
    void aRefusedScriptIsNotLaidOutAndItsReasonIsLoggedOnce(CapturedOutput log) {
        film.scriptState = Film.ScriptState.WRITING;
        when(store.find(film.id)).thenReturn(Optional.of(film.content().film()));
        when(writer.worstCase()).thenReturn(Duration.ofMinutes(20));
        when(references.keep(any())).thenReturn(true);
        when(references.read(film.id)).thenReturn(FilmReferences.Given.NOTHING);
        when(store.claimWriting(eq(film.id), any(), any(), any())).thenReturn(OptionalInt.of(1),
                OptionalInt.empty());
        when(writer.write(any(), any(), any(), any())).thenReturn(new ScriptWriter.Outcome.Broken(List.of(RULE)));
        when(store.failScript(eq(film.id), any(), any(), any())).thenReturn(true);

        FilmDrafting.Result refused = drafting.write(film.id);
        FilmDrafting.Result later = drafting.write(film.id);

        assertThat(refused).isEqualTo(FilmDrafting.Result.FAILED);
        assertThat(later).isEqualTo(FilmDrafting.Result.SKIPPED);
        verify(store).failScript(eq(film.id), any(), eq(FilmFailure.SCRIPT_REJECTED.code()), eq(Films.NOW));
        verify(store, never()).saveStoryboard(any(), any(), any(), any(), any());
        assertThat(log.getAll()).containsOnlyOnce("Script of film " + film.id + " failed: script_rejected: " + RULE)
                .containsOnlyOnce(RULE);
    }
}
