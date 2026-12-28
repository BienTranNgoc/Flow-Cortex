package com.flowcortex.film.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a model saw in one made clip, asked for by a press of the film's owner. It belongs to that clip for good: a
 * clip never changes. It is no try of the film: nothing a film makes, offers or costs asks for it.
 *
 * @param takeId    the try that made the clip
 * @param askedAt   when it was asked for last; it tells this ask from an earlier one of the same clip
 * @param asks      how often it was asked for
 * @param runId     the run that takes the clip's frames, or {@code null} until it started
 * @param claimedAt when a server last began to ask the model, or {@code null}
 * @param claims    how often one did for this ask
 * @param endedAt   {@code null} while the clip is being checked
 * @param findings  what may be wrong, empty when nothing was found; {@code null} until and unless it was judged
 */
public record SceneCheck(UUID takeId, Instant askedAt, int asks, UUID runId, Instant claimedAt, int claims,
        Instant endedAt, List<Finding> findings) {

    /** What may be wrong with a clip. All but {@code NO_PICTURE} are questions to the model. */
    public enum Finding {
        EXTRA_PEOPLE("extraPeople"),
        /** One frame split into several, or a jump of place or people. */
        PANELS_OR_CUT("panelsOrCut"),
        /** In a drawn film. */
        PHOTOREAL_PERSON("photorealPerson"),
        DRAWN_TEXT("drawnText"),
        /** The clip gives fewer than two frames. The worker says so, never the model. */
        NO_PICTURE(null);

        private final String field;

        Finding(String field) {
            this.field = field;
        }

        /** Where the model answers it with yes or no. */
        public String field() {
            return field;
        }
    }

    /** {@code CLEAR} means that nothing was found, {@code UNKNOWN} that the clip could not be checked. */
    public enum State {
        CHECKING, CLEAR, PROBLEM, UNKNOWN
    }

    /**
     * How a call of the model ended: {@code findings} or, when they are {@code null}, the code why there are none.
     *
     * @param model {@code null} when no model answered; the tokens are then 0
     */
    public record Judgement(List<Finding> findings, String unknownCode, String model, int inputTokens,
            int outputTokens) {

        public static Judgement unknown(String code) {
            return new Judgement(null, code, null, 0, 0);
        }
    }

    /**
     * What an answer of the model says: its findings, empty when it found nothing, or, when they are {@code null},
     * the code why it says nothing.
     */
    public record Answer(List<Finding> findings, String unknownCode) {
    }

    private static final Answer UNREADABLE = new Answer(null, "judge_unreadable");
    /** Where the model says first what it sees in each frame. */
    public static final String SEEN = "seen";
    /** Where it says next whether anything can be made out in the frames. */
    public static final String READABLE = "framesReadable";
    /** How many clips of one film are checked at once. */
    public static final int AT_ONCE = 3;
    /** How often a clip can be asked for in all, when it could not be judged. */
    public static final int MOST_ASKS = 3;
    /** How often a model is asked for one ask: once more after a server stopped in the middle. */
    public static final int MOST_CLAIMS = 2;
    /** A check without a result for longer than this has none. */
    public static final Duration GIVEN_UP = Duration.ofMinutes(10);
    /** A server that asked the model longer ago than this has stopped. */
    public static final Duration CLAIM_KEPT = Duration.ofMinutes(3);

    /** Strict, so that an answer that says two things is not read as one of them. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public boolean open() {
        return endedAt == null;
    }

    public boolean late(Instant now) {
        return askedAt.plus(GIVEN_UP).isBefore(now);
    }

    public State state(Instant now) {
        if (open()) {
            return late(now) ? State.UNKNOWN : State.CHECKING;
        }
        return findings == null ? State.UNKNOWN : findings.isEmpty() ? State.CLEAR : State.PROBLEM;
    }

    /** Whether the model may be asked now: nobody is asking it, and it would still answer in time. */
    public boolean claimable(Instant now) {
        return claims < MOST_CLAIMS && !claimed(now) && !askedAt.plus(GIVEN_UP).minus(CLAIM_KEPT).isBefore(now);
    }

    /** Whether every server that asked the model stopped before it had an answer. */
    public boolean lost(Instant now) {
        return claims >= MOST_CLAIMS && !claimed(now);
    }

    private boolean claimed(Instant now) {
        return claimedAt != null && !claimedAt.plus(CLAIM_KEPT).isBefore(now);
    }

    public static Optional<SceneCheck> of(Film.Content content, FilmTake clip) {
        return content.checks().stream().filter(check -> check.takeId().equals(clip.id())).findFirst();
    }

    /**
     * The clips a press looks at: those in use of a finished film that were never asked for, or could not be judged
     * and were asked for less than {@link #MOST_ASKS} times. A card has no clip.
     */
    public static List<FilmTake> toCheck(Film.Content content, Instant now) {
        if (content.film().deletedAt() != null || !FilmSituation.finished(content)) {
            return List.of();
        }
        return content.castScenes().stream()
                .flatMap(scene -> FilmSituation.result(content, FilmSituation.shot(scene)).stream())
                .filter(clip -> of(content, clip)
                        .map(check -> check.state(now) == State.UNKNOWN && check.asks() < MOST_ASKS)
                        .orElse(true))
                .toList();
    }

    /** The checks under way or waiting, in the order of the scenes. */
    public static List<SceneCheck> open(Film.Content content) {
        List<UUID> scenes = content.scenes().stream().map(Film.Scene::id).toList();
        return content.takes().stream()
                .filter(take -> take.kind() == FilmTake.Kind.CLIP)
                .sorted(Comparator.comparingInt((FilmTake clip) -> scenes.indexOf(clip.itemId()))
                        .thenComparingInt(FilmTake::tryNumber))
                .flatMap(clip -> of(content, clip).stream())
                .filter(SceneCheck::open)
                .toList();
    }

    /** What the model is asked about a clip; {@code drawn} is false for a live action film. */
    public static List<Finding> asked(boolean drawn) {
        return Stream.of(Finding.values())
                .filter(finding -> finding.field() != null && (drawn || finding != Finding.PHOTOREAL_PERSON))
                .toList();
    }

    /**
     * The findings the model answered with yes. There are none to tell when it did not answer everything with yes or
     * no, did not say first what it sees, or found nothing in frames it could not make out. Anything else in the
     * answer, such as a verdict of its own, is not read.
     */
    public static Answer read(String answer, boolean drawn) {
        JsonNode root;
        try {
            root = JSON.readTree(answer);
        } catch (JacksonException unreadable) {
            return UNREADABLE;
        }
        JsonNode seen = root.path(SEEN);
        JsonNode readable = root.path(READABLE);
        if (!root.isObject() || !seen.isArray() || seen.isEmpty() || !readable.isBoolean()
                || !seen.valueStream().allMatch(text -> text.isString() && !text.asString().isBlank())) {
            return UNREADABLE;
        }
        List<Finding> found = new ArrayList<>();
        for (Finding finding : asked(drawn)) {
            JsonNode said = root.path(finding.field());
            if (!said.isBoolean()) {
                return UNREADABLE;
            }
            if (said.booleanValue()) {
                found.add(finding);
            }
        }
        return found.isEmpty() && !readable.booleanValue() ? new Answer(null, "judge_unsure")
                : new Answer(List.copyOf(found), null);
    }
}
