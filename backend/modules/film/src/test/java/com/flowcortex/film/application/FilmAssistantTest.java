package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.film.application.FilmAssistant.Answer;
import com.flowcortex.film.application.FilmAssistant.Kind;
import com.flowcortex.film.application.FilmAssistant.Proposal;
import com.flowcortex.film.application.FilmAssistant.Question;
import com.flowcortex.film.application.FilmAssistant.Turn;
import com.flowcortex.film.domain.Films;
import com.flowcortex.film.infrastructure.AssistantUsageStore;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class FilmAssistantTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 24);
    private static final String REPLY = "{\"actions\":[{\"pick\":\"LOOK 1\",\"words\":\"áo bí mật\"},"
            + "{\"pick\":\"SHOOT\",\"words\":\"\"}],\"reply\":\"Lời đáp bí mật.\"}";

    private final Films film = new Films().storyboard();
    private final FilmService films = mock(FilmService.class);
    private final FilmViews views = mock(FilmViews.class);
    private final AssistantUsageStore usage = mock(AssistantUsageStore.class);
    private final LlmSlots llm = mock(LlmSlots.class);
    private final LlmTextCosts costs = mock(LlmTextCosts.class);
    private final Settings settings = mock(Settings.class);
    private final RateLimiters limiters = mock(RateLimiters.class);
    private final RateLimiter minute = mock(RateLimiter.class);

    @BeforeEach
    void answers() {
        FilmView view = ViewedFilms.of(film);
        when(films.get(film.owner, film.id)).thenReturn(film.content());
        when(views.of(any())).thenReturn(view);
        when(limiters.named("film-assistant-member")).thenReturn(minute);
        when(minute.tryAcquire(anyString())).thenReturn(Optional.empty());
        when(settings.get(FilmAskSettings.PER_DAY))
                .thenReturn(new SettingRead<>(100, 100, SettingSource.CONFIGURED));
        when(usage.count(any(), any(), anyInt())).thenReturn(true);
        when(llm.canServe("film-assistant")).thenReturn(true);
        when(costs.credits(anyString(), anyLong(), anyLong())).thenReturn(Optional.of(new BigDecimal("0.25")));
        answers(new LlmJsonResult.Answered(REPLY, "a-model", 4500, 90));
    }

    private void answers(LlmJsonResult result) {
        when(llm.generateJson(any(LlmSlotRequest.class))).thenReturn(result);
    }

    private FilmAssistant assistant() {
        return new FilmAssistant(films, views, usage, llm, costs, settings, limiters,
                Clock.fixed(Films.NOW, ZoneOffset.UTC));
    }

    private Answer ask(Question question) {
        return assistant().ask(film.owner, film.id, question);
    }

    private Answer ask() {
        return ask(new Question("Cho Na áo khác", null, null));
    }

    private LlmSlotRequest request() {
        ArgumentCaptor<LlmSlotRequest> request = ArgumentCaptor.forClass(LlmSlotRequest.class);
        verify(llm).generateJson(request.capture());
        return request.getValue();
    }

    private void isUnavailable(Question question) {
        assertThatThrownBy(() -> ask(question)).isInstanceOfSatisfying(LocalizedStatusException.class, e -> {
            assertThat(e.getStatusCode().value()).isEqualTo(503);
            assertThat(e.getBody().getProperties()).containsEntry("code", "FILM_ASSISTANT_UNAVAILABLE");
            assertThat(e.getMessage()).doesNotContain("bí mật");
        });
    }

    @Test
    void aQuestionIsCountedThenAskedOnceAndItsTokensAreAddedToThatDay() {
        Answer answer = ask();

        assertThat(answer).isEqualTo(new Answer("Lời đáp bí mật.",
                List.of(new Proposal(Kind.LOOK, film.girl.id(), "áo bí mật", 1)), true));
        InOrder order = inOrder(minute, usage, llm);
        order.verify(minute).tryAcquire(film.owner.toString());
        order.verify(usage).count(film.owner, DAY, 100);
        order.verify(llm).generateJson(any(LlmSlotRequest.class));
        order.verify(usage).answered(film.owner, DAY, 4500, 90, new BigDecimal("0.25"));
        LlmSlotRequest request = request();
        assertThat(request.slot()).isEqualTo("film-assistant");
        assertThat(request.temperature()).isZero();
        assertThat(request.deadline()).isEqualTo(Duration.ofSeconds(20));
        assertThat(request.systemInstruction()).isEqualTo(AssistantInstructions.INSTRUCTION);
        assertThat(request.userText()).contains("Cho Na áo khác", "LOOK 1");
        assertThat(request.responseSchemaJson()).contains("LOOK 1");
    }

    @Test
    void theFilmOfAnotherMemberReachesNoModelAndCountsNothing() {
        UUID stranger = UUID.randomUUID();
        when(films.get(stranger, film.id)).thenThrow(FilmService.notFound());

        assertThatThrownBy(() -> assistant().ask(stranger, film.id, new Question("Phim gì?", null, null)))
                .isInstanceOf(NotFoundException.class);

        verifyNoInteractions(minute, usage);
        verify(llm, never()).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void anEmptyQuestionIsRefusedBeforeAnythingIsCounted() {
        for (String empty : Arrays.asList(null, "", " \n ")) {
            assertThatThrownBy(() -> ask(new Question(empty, null, null))).isInstanceOfSatisfying(
                    UnprocessableEntityException.class, e -> assertThat(e.getCode()).isEqualTo("FILM_QUESTION"));
        }
        verifyNoInteractions(minute, usage);
    }

    @Test
    void withoutAModelToReachNothingIsCounted() {
        when(llm.canServe("film-assistant")).thenReturn(false);

        isUnavailable(new Question("Phim gì?", null, null));

        verifyNoInteractions(minute, usage);
        verify(llm, never()).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void aboveTheLimitOfAMinuteOrADayNoModelIsAskedAndTheMemberIsToldWhenItOpens() {
        when(minute.tryAcquire(anyString())).thenReturn(Optional.of(Duration.ofSeconds(3)));
        assertThatThrownBy(this::ask).isInstanceOfSatisfying(FilmAskLimitException.class, e -> {
            assertThat(e.code()).isEqualTo("FILM_ASKS_PER_MINUTE");
            assertThat(e.limit()).isEqualTo(20);
            assertThat(e.reopensAt()).isEqualTo(Films.NOW.plusSeconds(3));
        });
        verifyNoInteractions(usage);

        when(minute.tryAcquire(anyString())).thenReturn(Optional.empty());
        when(usage.count(any(), any(), anyInt())).thenReturn(false);
        assertThatThrownBy(this::ask).isInstanceOfSatisfying(FilmAskLimitException.class, e -> {
            assertThat(e.code()).isEqualTo("FILM_ASKS_PER_DAY");
            assertThat(e.limit()).isEqualTo(100);
            assertThat(e.reopensAt()).isEqualTo(Instant.parse("2026-12-24T17:00:00Z"));
        });
        verify(llm, never()).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void aQuestionThatCannotBeCountedIsNotAsked() {
        doThrow(new IllegalStateException("down")).when(usage).count(any(), any(), anyInt());

        isUnavailable(new Question("Phim gì?", null, null));

        verify(llm, never()).generateJson(any(LlmSlotRequest.class));
    }

    @Test
    void everyTroubleOfTheProviderIsNotAvailableIsNotAskedAgainAndIsLoggedByItsKind(CapturedOutput log) {
        Question question = new Question("Câu hỏi bí mật", null, List.of(new Turn(true, "Lượt trước bí mật")));
        int asked = 0;
        for (LlmJsonResult.Kind kind : LlmJsonResult.Kind.values()) {
            answers(new LlmJsonResult.Failed(kind));
            isUnavailable(question);
            verify(llm, times(++asked)).generateJson(any(LlmSlotRequest.class));
            assertThat(log.getAll()).contains("error=" + kind.name());
        }
        answers(new LlmJsonResult.Blocked("SAFETY: bí mật"));
        isUnavailable(question);
        answers(null);
        isUnavailable(question);
        when(llm.generateJson(any(LlmSlotRequest.class))).thenThrow(new IllegalStateException("bí mật"));
        isUnavailable(question);

        assertThat(log.getAll()).contains("error=BLOCKED", "error=java.lang.IllegalStateException")
                .doesNotContain("bí mật");
        verify(usage, times(asked + 3)).count(film.owner, DAY, 100);
        verify(usage, never()).answered(any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void anAnswerWithoutAReplyIsNotAvailableAndItsTokensAreCounted(CapturedOutput log) {
        answers(new LlmJsonResult.Answered("{\"actions\":[],\"bí mật\":1}", "a-model", 4500, 7));

        isUnavailable(new Question("Phim gì?", null, null));

        verify(usage).answered(eq(film.owner), eq(DAY), eq(4500), eq(7), any());
        assertThat(log.getAll()).contains("error=UNREADABLE").doesNotContain("bí mật");
    }

    @Test
    void tokensThatCannotBeWrittenGiveAWarningAndTheAnswerStillComes(CapturedOutput log) {
        doThrow(new IllegalStateException("down")).when(usage)
                .answered(any(), any(), anyInt(), anyInt(), any());

        assertThat(ask().reply()).isEqualTo("Lời đáp bí mật.");

        assertThat(log.getAll()).contains("were not added to the day");
    }

    @Test
    void anAnswerWithNothingLeftOutSaysSoInItsOneLineOfTheLog(CapturedOutput log) {
        answers(new LlmJsonResult.Answered("{\"actions\":[{\"pick\":\"LOOK 1\",\"words\":\"áo xanh\"}],"
                + "\"reply\":\"Bạn bấm nút bên dưới.\"}", "a-model", 4500, 90));

        assertThat(ask().dropped()).isFalse();

        assertThat(log.getAll()).containsOnlyOnce("film=" + film.id).contains("film=" + film.id + " model=a-model "
                + "inputTokens=4500 outputTokens=90 proposed=[LOOK] dropped=[] error=null");
    }

    @Test
    void theLogTellsKindsAndReasonsAndNoWordOfAnybody(CapturedOutput log) {
        ask(new Question("Câu hỏi bí mật", film.first.id(), List.of(new Turn(true, "Lượt trước bí mật"))));

        assertThat(log.getAll()).contains("film=" + film.id + " model=a-model inputTokens=4500 outputTokens=90 "
                + "proposed=[LOOK] dropped=[null:NOT_OFFERED] error=null").doesNotContain("bí mật", "Dạ.", "Đèn");
    }

    @Test
    void aLongQuestionIsCutAndOfTheEarlierTurnsTheLastEightAreToldEachCut() {
        List<Turn> earlier = new java.util.ArrayList<>(IntStream.rangeClosed(1, 9)
                .mapToObj(i -> new Turn(i % 2 == 1, "lượt " + i + " " + "ế".repeat(400))).toList());
        earlier.add(null);
        earlier.add(new Turn(false, null));
        earlier.add(new Turn(true, "  "));

        ask(new Question("ề".repeat(601), null, earlier));

        String text = request().userText();
        assertThat(text).contains("ề".repeat(600)).doesNotContain("ề".repeat(601)).doesNotContain("lượt 1 ")
                .contains("You: lượt 2 " + "ế".repeat(293) + "\nOwner: lượt 3 ")
                .contains("Owner: lượt 9 " + "ế".repeat(293) + "\n<<<END SAID BEFORE>>>");
    }

    @Test
    void theWordsOfAQuestionAreInNoText() {
        Question question = new Question("bí mật", film.first.id(), List.of(new Turn(true, "bí mật")));

        assertThat(question.toString() + question.earlier() + new Answer("bí mật",
                List.of(new Proposal(Kind.CARD, film.first.id(), "bí mật", null)), false)).doesNotContain("bí mật");
    }

    @Test
    void aMissingSlotStopsTheStartup() {
        when(llm.jsonWorstCase("film-assistant")).thenThrow(new IllegalArgumentException("film-assistant"));

        assertThatThrownBy(this::assistant).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("film-assistant");
    }
}
