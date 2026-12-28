package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.application.SceneCheckWork.Ready;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.film.infrastructure.SceneCheckStore.Asked;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedStatusException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SceneChecksTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 24);

    private final Films film = new Films().finished();
    private final FilmService films = mock(FilmService.class);
    private final SceneCheckStore store = mock(SceneCheckStore.class);
    private final SceneCheckWork work = mock(SceneCheckWork.class);
    private final SceneJudge judge = mock(SceneJudge.class);
    private final Settings settings = mock(Settings.class);
    private final SceneChecks checks = new SceneChecks(films, store, work, judge, settings,
            Clock.fixed(Films.NOW, ZoneOffset.UTC));
    private final UUID first = film.clip(film.first).id();
    private final UUID second = film.clip(film.second).id();

    @BeforeEach
    void stored() {
        when(films.get(film.owner, film.id)).thenAnswer(call -> film.content());
        when(settings.get(FilmCheckSettings.PER_DAY))
                .thenReturn(new SettingRead<>(100, 100, SettingSource.CONFIGURED));
        when(judge.available()).thenReturn(true);
    }

    @AfterEach
    void stop() {
        checks.stop();
    }

    private void answers(Asked asked) {
        when(store.ask(any(), any(), any(), anyInt(), any())).thenReturn(asked);
    }

    @Test
    void aPressAsksForTheClipsInUseAndBeginsAtOnce() {
        answers(Asked.ASKED);

        checks.press(film.owner, film.id);

        verify(store).ask(film.content().film(), List.of(first, second), DAY, 100, Films.NOW);
        verify(work, timeout(5000)).advance(film.id);
    }

    @Test
    void aFilmThatIsNotFinishedIsNotChecked() {
        Films board = new Films().storyboard();
        when(films.get(board.owner, board.id)).thenReturn(board.content());

        assertThatThrownBy(() -> checks.press(board.owner, board.id))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.getCode()).isEqualTo("FILM_ACTION_NOT_OFFERED"));
        verifyNoInteractions(store, work);
    }

    @Test
    void withoutTheModelThePressIsRefusedAndNothingIsStored() {
        when(judge.available()).thenReturn(false);

        assertThatThrownBy(() -> checks.press(film.owner, film.id)).isInstanceOf(LocalizedStatusException.class);
        verifyNoInteractions(store, work);
    }

    @Test
    void aPressWithNothingToCheckIsNoErrorAndCountsNothing() {
        film.checked(film.clip(film.first), List.of());
        film.checking(film.clip(film.second), Films.NOW);

        checks.press(film.owner, film.id);

        verifyNoInteractions(store);
    }

    @Test
    void aPressAboveTheDaysLimitSaysWhenTheNextDayOpens() {
        answers(Asked.DAY_FULL);

        assertThatThrownBy(() -> checks.press(film.owner, film.id))
                .isInstanceOfSatisfying(FilmCheckLimitException.class, e -> {
                    assertThat(e.limit()).isEqualTo(100);
                    assertThat(e.reopensAt()).isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
                });
        verifyNoInteractions(work);
    }

    @Test
    void aJudgedClipGivesItsPlaceToTheNextOneAndOneNotJudgedWaitsForTheSweep() {
        FilmTake clip = film.clip(film.first);
        Ready judged = new Ready(film.content(), clip, film.checking(clip, Films.NOW), null);
        Ready refused = new Ready(film.content(), clip, film.checking(clip, Films.NOW), null);
        when(work.advance(film.id)).thenReturn(List.of(judged), List.of(refused));
        when(work.judge(judged)).thenReturn(true);

        checks.advance(film.id);

        InOrder order = inOrder(work);
        order.verify(work, timeout(5000)).advance(film.id);
        order.verify(work, timeout(5000)).judge(judged);
        order.verify(work, timeout(5000)).advance(film.id);
        order.verify(work, timeout(5000)).judge(refused);
        verifyNoMoreInteractions(work);
    }

    @Test
    void workThatFailsReachesNobody(CapturedOutput log) {
        doThrow(new IllegalStateException("bí mật")).when(work).advance(film.id);

        checks.advance(film.id);

        // The line is written by the catch itself; without it the thread would end with the message in its trace.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(log.getAll())
                .contains("Checks of film " + film.id + " stopped", "java.lang.IllegalStateException"));
        assertThat(log.getAll()).doesNotContain("bí mật");
        verify(work, never()).judge(any());
    }
}
