package com.flowcortex.film.application;

import static com.flowcortex.film.domain.SceneCheck.Finding.EXTRA_PEOPLE;
import static com.flowcortex.film.domain.SceneCheck.Finding.NO_PICTURE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.application.SceneCheckWork.Ready;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.FilmTake;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.domain.SceneCheck;
import com.flowcortex.film.domain.SceneCheck.Judgement;
import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.film.infrastructure.SceneCheckStore;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.RunResultView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunState;
import com.flowcortex.workflow.api.SystemRuns;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SceneCheckWorkTest {

    private static final RunResultView.Output FRAMES =
            new RunResultView.Output("frames.jpg", "media", "k/frames.jpg", "image/jpeg", 9);
    private static final LocalDate DAY = LocalDate.of(2026, 12, 24);

    private final Films film = new Films().finished();
    private final FilmStore films = mock(FilmStore.class);
    private final SceneCheckStore checks = mock(SceneCheckStore.class);
    private final SceneJudge judge = mock(SceneJudge.class);
    private final SystemRuns runs = mock(SystemRuns.class);
    private final LlmTextCosts costs = mock(LlmTextCosts.class);
    private final FilmTake first = film.clip(film.first);

    @BeforeEach
    void stored() {
        when(films.read(film.id)).thenAnswer(call -> Optional.of(film.content()));
        when(checks.claim(any(), any(), anyInt(), any())).thenReturn(true);
        when(costs.credits(any(), anyLong(), anyLong())).thenReturn(Optional.empty());
    }

    private SceneCheckWork work(Instant now) {
        return new SceneCheckWork(films, checks, judge, runs, costs, Clock.fixed(now, ZoneOffset.UTC));
    }

    private List<Ready> advance() {
        return work(Films.NOW).advance(film.id);
    }

    /** The clip asked for at the moment of the test, without a run yet. */
    private SceneCheck asked(FilmTake clip) {
        return film.checked(new SceneCheck(clip.id(), Films.NOW, 1, null, null, 0, null, null));
    }

    private String key(SceneCheck check) {
        return "film:" + film.id + ":CHECK:" + check.takeId() + ":" + check.askedAt().toEpochMilli();
    }

    private UUID starts(SceneCheck check) {
        UUID run = UUID.randomUUID();
        RunView started = mock(RunView.class);
        when(started.id()).thenReturn(run);
        when(runs.start(eq(film.owner), any(), eq(0L), eq(key(check)))).thenReturn(started);
        return run;
    }

    /** The first clip's frames asked for before, that run in this state. */
    private SceneCheck ran(String status, String code, String output, RunResultView.Output... files) {
        SceneCheck check = film.checking(first, Films.NOW);
        when(runs.states(film.owner, List.of(check.runId()))).thenReturn(List.of(new SystemRunState(check.runId(),
                status, code, "said: bí mật", 0, Films.NOW, null, List.of(new SystemRunState.Step(1, "clip_frames",
                        status, code, output, List.of(files))))));
        return check;
    }

    @Test
    void theFramesOfAClipAreTakenForNothingUnderTheKeyOfThisAsk() {
        SceneCheck check = asked(first);
        UUID run = starts(check);

        assertThat(advance()).isEmpty();

        verify(checks).running(check, run);
        ArgumentCaptor<SystemRunRequest> request = ArgumentCaptor.forClass(SystemRunRequest.class);
        verify(runs).start(eq(film.owner), request.capture(), eq(0L), eq(key(check)));
        assertThat(request.getValue()).isEqualTo(FilmRunRequests.frames(film.content(), first));
        verifyNoInteractions(judge);
    }

    @Test
    void threeClipsOfAFilmAreUnderWayAtOnceAndOneThatEndsGivesItsPlace() {
        List<SceneCheck> asked = askedInAFilmOf(5);
        fails(asked.getFirst(), new NotFoundException(new LocalizedMessage("gone"), "GONE"));

        advance();

        verify(checks).end(asked.getFirst(), "source_missing", Films.NOW);
        asked.subList(1, 4).forEach(check -> verify(checks).running(eq(check), any()));
        verify(checks, never()).running(eq(asked.getLast()), any());
    }

    /** The clips of a film of so many scenes, all asked for now; every run starts unless a test says otherwise. */
    private List<SceneCheck> askedInAFilmOf(int scenes) {
        List<Film.Scene> all = new ArrayList<>(List.of(film.first, film.second));
        while (all.size() < scenes) {
            Film.Scene scene = film.scene(4);
            film.done(FilmTake.Kind.PICTURE, scene.id());
            film.done(FilmTake.Kind.CLIP, scene.id());
            all.add(scene);
        }
        RunView started = mock(RunView.class);
        when(started.id()).thenReturn(UUID.randomUUID());
        when(runs.start(any(), any(), anyLong(), anyString())).thenReturn(started);
        return all.stream().map(scene -> asked(film.clip(scene))).toList();
    }

    private void fails(SceneCheck check, RuntimeException trouble) {
        when(runs.start(any(), any(), anyLong(), eq(key(check)))).thenThrow(trouble);
    }

    @Test
    void aFrameRunThatHasAPriceIsRefusedAndEndsTheCheck() {
        SceneCheck check = asked(first);
        when(runs.start(any(), any(), anyLong(), anyString()))
                .thenThrow(new ConflictException(new LocalizedMessage("price"), "SYSTEM_RUN_PRICE_CHANGED"));

        advance();

        verify(checks).end(check, "price_changed", Films.NOW);
    }

    @Test
    void aStartThatFailsIsTriedAgainAndHoldsNoOtherClip() {
        List<SceneCheck> asked = askedInAFilmOf(4);
        asked.subList(0, 3).forEach(check -> fails(check, new IllegalStateException("bí mật")));

        advance();

        verify(checks).running(eq(asked.getLast()), any());
        verify(checks, never()).end(any(), any(), any());

        advance();

        asked.forEach(check -> verify(runs, times(2)).start(any(), any(), anyLong(), eq(key(check))));
    }

    @Test
    void aClipWithoutFramesGivesItsPlaceToTheNextOneAtOnce() {
        List<SceneCheck> asked = askedInAFilmOf(4);
        SceneCheck empty = ran("completed", null, "{\"frames\":0}");

        advance();

        verify(checks).found(empty, List.of(NO_PICTURE), SceneJudge.RULES, Films.NOW);
        asked.subList(1, 4).forEach(check -> verify(checks).running(eq(check), any()));
    }

    @Test
    void takenFramesAreReadyToBeJudged() {
        SceneCheck check = ran("completed", null, "{\"frames\":4}", FRAMES);

        assertThat(advance()).containsExactly(new Ready(film.content(), first, check, FRAMES));
        verify(checks, never()).end(any(), any(), any());
    }

    @Test
    void aClipWithFewerThanTwoFramesIsAProblemWithoutTheModel() {
        for (String output : List.of("{\"frames\":0}", "{\"frames\":1}")) {
            SceneCheck check = ran("completed", null, output);

            assertThat(advance()).isEmpty();
            verify(checks).found(check, List.of(NO_PICTURE), SceneJudge.RULES, Films.NOW);
        }
        verifyNoInteractions(judge);
    }

    @Test
    void anyOtherEndOfTheFrameRunIsUnknown() {
        for (String output : new String[] {null, "text", "{}", "{\"frames\":\"0\"}", "{\"frames\":-1}",
                "{\"frames\":4}"}) {
            SceneCheck check = ran("completed", null, output);
            assertThat(advance()).isEmpty();
            verify(checks).end(check, "output_unreadable", Films.NOW);
        }
        SceneCheck failed = ran("error", "input_rejected", null);
        advance();
        verify(checks).end(failed, "input_rejected", Films.NOW);
        SceneCheck cancelled = ran("cancelled", null, null);
        advance();
        verify(checks).end(cancelled, "run_failed", Films.NOW);
        SceneCheck missing = ran("completed", null, "{\"frames\":4}", FRAMES);
        when(runs.states(any(), any())).thenReturn(List.of());
        advance();
        verify(checks).end(missing, "run_missing", Films.NOW);

        verify(checks, never()).found(any(), any(), anyInt(), any());
    }

    @Test
    void aRunUnderWayIsLeftAloneAndACheckOutOfTimeIsNotWorkedOn() {
        ran("running", null, null);

        assertThat(advance()).isEmpty();
        assertThat(work(Films.NOW.plus(Duration.ofMinutes(11))).advance(film.id)).isEmpty();

        verify(runs).states(any(), any());
        verifyNoInteractions(checks);
    }

    @Test
    void aCheckAnotherServerIsAtIsLeftAndOneTwoServersLostEnds() {
        UUID run = UUID.randomUUID();
        film.checked(new SceneCheck(first.id(), Films.NOW, 1, run, Films.NOW, 1, null, null));
        assertThat(advance()).isEmpty();
        verifyNoInteractions(checks, runs);

        SceneCheck lost = film.checked(new SceneCheck(first.id(), Films.NOW, 1, run, Films.NOW, 2, null, null));
        Instant later = Films.NOW.plusSeconds(181);
        assertThat(work(later).advance(film.id)).isEmpty();
        verify(checks).end(lost, "judge_lost", later);
    }

    @Test
    void nothingIsDoneForADeletedFilm() {
        asked(first);
        film.deletedAt = Films.NOW;

        assertThat(advance()).isEmpty();
        verifyNoInteractions(checks, runs, judge);
    }

    private Ready ready() {
        return new Ready(film.content(), first, film.checking(first, Films.NOW), FRAMES);
    }

    private void judges(Judgement judgement) {
        when(judge.judge(any(), any(), any(), any())).thenReturn(judgement);
    }

    @Test
    void theModelIsAskedUnderAClaimAndItsAnswerStoredWithWhatItCost() {
        Ready ready = ready();
        Judgement people = new Judgement(List.of(EXTRA_PEOPLE), null, "a-model", 3000, 90);
        judges(people);
        when(costs.credits("a-model", 3000, 90)).thenReturn(Optional.of(new BigDecimal("0.5")));
        when(checks.judged(any(), any(), any(), any(), anyInt(), any(), any(), any())).thenReturn(true);

        assertThat(work(Films.NOW).judge(ready)).isTrue();

        ArgumentCaptor<UUID> claim = ArgumentCaptor.forClass(UUID.class);
        verify(checks).claim(eq(ready.check()), claim.capture(), eq(4), eq(Films.NOW));
        verify(judge).judge(ready.content(), first, FRAMES, Films.NOW.plusSeconds(60));
        verify(checks).judged(film.owner, ready.check(), claim.getValue(), people, SceneJudge.RULES,
                new BigDecimal("0.5"), DAY, Films.NOW);
    }

    @Test
    void noWordOfTheMemberOrTheDirectionIsLogged(CapturedOutput log) {
        film.with(first, new FilmTake.With(null, null, "chỉ dẫn bí mật"), false, null);
        SceneCheck check = asked(first);
        when(runs.start(any(), any(), anyLong(), anyString()))
                .thenThrow(new IllegalStateException("chỉ dẫn bí mật"));
        advance();
        when(judge.judge(any(), any(), any(), any()))
                .thenReturn(new Judgement(List.of(EXTRA_PEOPLE), null, "a-model", 1, 1));
        work(Films.NOW).judge(new Ready(film.content(), film.clip(film.first), check, FRAMES));

        assertThat(log.getAll()).contains("take=" + first.id(), "java.lang.IllegalStateException", "EXTRA_PEOPLE")
                .doesNotContain("bí mật", "Trong cảnh", "A girl", "Đèn");
    }

    @Test
    void withoutTheClaimTheModelIsNotAsked() {
        Ready ready = ready();
        when(checks.claim(any(), any(), anyInt(), any())).thenReturn(false);

        assertThat(work(Films.NOW).judge(ready)).isFalse();

        verifyNoInteractions(judge);
    }

    @Test
    void aPriceThatIsUnknownOrCannotBeReadLosesNoAnswer() {
        judges(new Judgement(List.of(), null, "a-model", 3000, 90));
        work(Films.NOW).judge(ready());
        when(costs.credits(any(), anyLong(), anyLong())).thenThrow(new IllegalStateException("no prices"));
        work(Films.NOW).judge(ready());

        verify(checks, times(2)).judged(any(), any(), any(), any(), anyInt(), eq(BigDecimal.ZERO), any(), any());
    }

    @Test
    void aServerThatStopsLeavesTheClaimToTheNextOne() {
        when(judge.judge(any(), any(), any(), any())).thenAnswer(call -> {
            Thread.currentThread().interrupt();
            return Judgement.unknown("judge_failed");
        });
        try {
            assertThat(work(Films.NOW).judge(ready())).isFalse();
        } finally {
            Thread.interrupted();
        }

        verify(checks, never()).judged(any(), any(), any(), any(), anyInt(), any(), any(), any());
    }
}
