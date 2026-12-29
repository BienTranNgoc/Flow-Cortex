package com.flowcortex.film.application;

import com.flowcortex.film.application.AssistantChoices.Choice;
import com.flowcortex.film.domain.Film;
import com.flowcortex.film.domain.ScriptCheck;
import com.flowcortex.film.infrastructure.AssistantUsageStore;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmTextCosts;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers its owner's questions about a film and proposes presses the film offers. It reads the film and writes only
 * how often it was asked and what that cost: a proposal does nothing until the owner presses the button the page makes
 * of it. The question, the earlier turns and the words of the film go to the model's provider; nothing about the
 * member does, and none of it is stored or logged.
 */
@Service
public class FilmAssistant {

    static final String SLOT = "film-assistant";
    static final int MAX_QUESTION = 600;
    static final int MAX_EARLIER = 8;
    static final int MAX_TURN = 300;
    private static final Duration DEADLINE = Duration.ofSeconds(20);
    private static final Logger LOG = LoggerFactory.getLogger(FilmAssistant.class);

    /** What a proposal presses. */
    public enum Kind {
        /** Draw the picture of a scene again; without words, with the note in use. */
        PICTURE(false),
        /** Change how a character or place looks, or without an id all scene pictures. */
        LOOK(true),
        /** Give a line other words. */
        LINE(true),
        /** Try a change on the picture of a shot scene. */
        TRY(true),
        /** Shoot a scene again; without words, with the direction in use. */
        CLIP(false),
        /** Change the words of a card. */
        CARD(true);

        private final boolean needsWords;

        Kind(boolean needsWords) {
            this.needsWords = needsWords;
        }

        boolean needsWords() {
            return needsWords;
        }
    }

    /** A question; {@code sceneId} is the scene the member picked and {@code earlier} the talk so far, oldest first. */
    @Schema(name = "FilmQuestion")
    public record Question(
            @Schema(requiredMode = RequiredMode.REQUIRED) String question,
            UUID sceneId,
            List<Turn> earlier) {

        /** Without the member's words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Question[sceneId=" + sceneId + "]";
        }
    }

    /** Something said before, by the member ({@code mine}) or by the assistant. */
    @Schema(name = "FilmTurn")
    public record Turn(
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean mine,
            @Schema(requiredMode = RequiredMode.REQUIRED) String text) {

        /** Without the words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Turn[mine=" + mine + "]";
        }
    }

    /** The reply and at most three proposals; {@code dropped} says that one more was left out. */
    @Schema(name = "FilmAssistantAnswer")
    public record Answer(
            @Schema(requiredMode = RequiredMode.REQUIRED) String reply,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<Proposal> proposals,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean dropped) {

        /** Without the words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Answer[proposals=" + proposals + ", dropped=" + dropped + "]";
        }
    }

    /**
     * A press the film offered when it was proposed. The page prices it from the film it shows.
     *
     * @param id    the scene, line, character or place, {@code null} for a look of all scene pictures
     * @param words the whole new note, look, line, change, direction or card text, exactly as the press sends it;
     *              {@code null} keeps what is in use
     * @param after the number of tries the film showed for the item; {@code null} for a look of all and for a card
     */
    @Schema(name = "FilmProposal")
    public record Proposal(
            @Schema(requiredMode = RequiredMode.REQUIRED) Kind kind,
            UUID id,
            String words,
            Integer after) {

        /** Without the words, so that no log line holds them. */
        @Override
        public String toString() {
            return "Proposal[kind=" + kind + ", id=" + id + ", after=" + after + "]";
        }
    }

    private final FilmService films;
    private final FilmViews views;
    private final AssistantUsageStore usage;
    private final LlmSlots llm;
    private final LlmTextCosts costs;
    private final Settings settings;
    private final RateLimiter minute;
    private final Clock clock;

    /** Stops the startup, naming the slot, when it is not configured. */
    FilmAssistant(FilmService films, FilmViews views, AssistantUsageStore usage, LlmSlots llm, LlmTextCosts costs,
            Settings settings, RateLimiters limiters, Clock clock) {
        this.films = films;
        this.views = views;
        this.usage = usage;
        this.llm = llm;
        this.costs = costs;
        this.settings = settings;
        this.minute = limiters.named(FilmAskSettings.MINUTE);
        this.clock = clock;
        llm.jsonWorstCase(SLOT);
    }

    /**
     * Asks a model once, outside any transaction. A question is counted before that and stays counted when no answer
     * comes, because it may have been paid.
     *
     * @throws NotFoundException            for a film that is not the caller's
     * @throws UnprocessableEntityException for an empty question
     * @throws FilmAskLimitException        above the limit of a minute or a day
     * @throws LocalizedStatusException     503 while film studio is switched off, when the model cannot be reached or
     *                                      gives no usable answer in time, and when the question cannot be counted
     */
    public Answer ask(UUID ownerId, UUID filmId, Question question) {
        Film.Content content = films.get(ownerId, filmId);
        String asked = plain(question.question(), MAX_QUESTION);
        if (asked.isEmpty()) {
            throw new UnprocessableEntityException(new LocalizedMessage("film.assistant.question"), "FILM_QUESTION");
        }
        if (!llm.canServe(SLOT)) {
            throw unavailable();
        }
        LocalDate day = count(ownerId, filmId);
        FilmView film = views.of(content);
        List<Choice> choices = AssistantChoices.of(film);
        String material = AssistantInstructions.material(film, choices, asked, question.sceneId(),
                earlier(question.earlier()));
        String trouble;
        LlmJsonResult.Answered answered = null;
        AssistantAnswer answer = null;
        try {
            LlmJsonResult result = llm.generateJson(new LlmSlotRequest(SLOT, AssistantInstructions.INSTRUCTION,
                    material, AssistantInstructions.schema(choices), 0.0, DEADLINE, null));
            trouble = switch (result) {
                case LlmJsonResult.Answered it -> {
                    answered = it;
                    answer = AssistantAnswer.read(it.json(), choices).orElse(null);
                    yield answer == null ? "UNREADABLE" : null;
                }
                case LlmJsonResult.Blocked blocked -> "BLOCKED";
                case LlmJsonResult.Failed failed -> failed.kind().name();
            };
        } catch (RuntimeException e) {
            // Without its message, which may hold what was sent.
            trouble = e.getClass().getName();
        }
        if (answered != null) {
            spent(ownerId, day, answered);
        }
        LOG.info("Film assistant asked: film={} model={} inputTokens={} outputTokens={} proposed={} dropped={} error={}",
                filmId, answered == null ? null : answered.model(), answered == null ? 0 : answered.inputTokens(),
                answered == null ? 0 : answered.outputTokens(),
                answer == null ? List.of() : answer.proposals().stream().map(Proposal::kind).toList(),
                answer == null ? List.of() : answer.drops(), trouble);
        if (answer == null) {
            throw unavailable();
        }
        return new Answer(answer.reply(), answer.proposals(), !answer.drops().isEmpty());
    }

    /** Counts the question against both limits and gives the day it is counted on. */
    private LocalDate count(UUID ownerId, UUID filmId) {
        Instant now = clock.instant();
        minute.tryAcquire(ownerId.toString()).ifPresent(wait -> {
            throw FilmAskLimitException.perMinute(FilmAskSettings.PER_MINUTE, now.plus(wait));
        });
        LocalDate day = FilmCheckSettings.day(now);
        int perDay;
        boolean counted;
        try {
            perDay = settings.get(FilmAskSettings.PER_DAY).effective();
            counted = usage.count(ownerId, day, perDay);
        } catch (RuntimeException e) {
            LOG.warn("A question about a film was not counted, so no model is asked: film={}", filmId, e);
            throw unavailable();
        }
        if (!counted) {
            throw FilmAskLimitException.perDay(perDay, FilmCheckSettings.reopensAt(day));
        }
        return day;
    }

    /** Adds the tokens of an answer to its day. An answer that was paid for is not lost over it. */
    private void spent(UUID ownerId, LocalDate day, LlmJsonResult.Answered answered) {
        try {
            usage.answered(ownerId, day, answered.inputTokens(), answered.outputTokens(),
                    costs.credits(answered.model(), answered.inputTokens(), answered.outputTokens())
                            .orElse(BigDecimal.ZERO));
        } catch (RuntimeException e) {
            LOG.warn("The tokens of an answer were not added to the day: model={} inputTokens={} outputTokens={}",
                    answered.model(), answered.inputTokens(), answered.outputTokens(), e);
        }
    }

    /** The last turns that say something, oldest first. They come from the browser, so they prove nothing. */
    private static List<Turn> earlier(List<Turn> told) {
        List<Turn> turns = told == null ? List.of() : told.stream().filter(Objects::nonNull)
                .map(turn -> new Turn(turn.mine(), plain(turn.text(), MAX_TURN)))
                .filter(turn -> !turn.text().isEmpty())
                .toList();
        return turns.subList(Math.max(0, turns.size() - MAX_EARLIER), turns.size());
    }

    private static String plain(String text, int most) {
        return text == null ? "" : ScriptCheck.cut(text.strip(), most);
    }

    private static LocalizedStatusException unavailable() {
        LocalizedStatusException refusal = new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                new LocalizedMessage("film.assistant.unavailable"));
        refusal.getBody().setProperty("code", "FILM_ASSISTANT_UNAVAILABLE");
        return refusal;
    }
}
