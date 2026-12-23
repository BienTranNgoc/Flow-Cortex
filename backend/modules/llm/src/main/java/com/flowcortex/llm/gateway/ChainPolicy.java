package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult.Kind;

/**
 * What a model chain does after one attempt, as pure functions. JSON calls retry quota refusals after
 * the wait; speech calls move on at once because a daily quota does not come back within any wait, and
 * give every later voice model one request only. A chat turn moves on from a quota refusal at once too, since a
 * person is waiting for it.
 */
public final class ChainPolicy {

    private static final int UNAUTHORIZED = 401;

    private static final int FORBIDDEN = 403;

    private static final int NOT_FOUND = 404;

    enum Mode {
        JSON,
        SPEECH,
        CHAT
    }

    enum Verdict {
        RETRY_AFTER_WAIT,
        NEXT_MODEL,
        STOP
    }

    private ChainPolicy() {
    }

    /** The attempts model number {@code modelIndex} gets. */
    static int attemptsFor(Mode mode, int modelIndex, int configuredAttempts) {
        return mode == Mode.SPEECH && modelIndex > 0 ? 1 : configuredAttempts;
    }

    /**
     * The step after attempt number {@code attempt} of {@code attempts}. {@code failure} is {@code null}
     * when the attempt ended with an answer or a safety block. An interrupted attempt never reaches here.
     */
    static Verdict next(Mode mode, int attempt, int attempts, Kind failure) {
        if (failure == null || failure == Kind.UNUSABLE) {
            return Verdict.STOP;
        }
        if (failure == Kind.REJECTED) {
            return mode == Mode.SPEECH ? Verdict.STOP : Verdict.NEXT_MODEL;
        }
        if (failure == Kind.QUOTA_EXCEEDED && mode != Mode.JSON) {
            return Verdict.NEXT_MODEL;
        }
        return attempt < attempts ? Verdict.RETRY_AFTER_WAIT : Verdict.NEXT_MODEL;
    }

    /**
     * Whether a failure says something about the model, so that the cooldown counts it. A refused request counts
     * only when the provider refused the key or did not know the model.
     */
    static boolean modelFault(Kind failure, int status) {
        return switch (failure) {
            case TIMEOUT, UPSTREAM, UNREACHABLE, QUOTA_EXCEEDED -> true;
            case REJECTED -> status == UNAUTHORIZED || status == FORBIDDEN || status == NOT_FOUND;
            case UNUSABLE -> false;
        };
    }

    /**
     * How a call that gave up is reported. An answer without usable content stays as it is; otherwise
     * a spent quota outranks any later outage, since it is what the caller can act on.
     */
    static Kind finalKind(Kind last, boolean quotaRemembered) {
        if (last == Kind.UNUSABLE) {
            return Kind.UNUSABLE;
        }
        return quotaRemembered ? Kind.QUOTA_EXCEEDED : last;
    }
}
