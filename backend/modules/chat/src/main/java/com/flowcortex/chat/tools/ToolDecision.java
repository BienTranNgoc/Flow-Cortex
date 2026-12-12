package com.flowcortex.chat.tools;

import java.util.List;
import java.util.Locale;

/** What {@link ToolDecider} says to do with one tool call the model made. */
public sealed interface ToolDecision {

    /** Why a call is refused without being looked at any further. */
    enum RefuseReason {
        /** The name is on the forbidden list. */
        FORBIDDEN,
        /** No tool has that name. */
        UNKNOWN,
        /** The tool exists but is for the server's own code. */
        SERVER_ONLY,
        /** The tool exists but this surface does not offer it. */
        NOT_ALLOWED,
        /** The tool already got its share of invalid calls this turn. */
        TOO_MANY_INVALID
    }

    /** Do not run it; the model gets a refusal. */
    record Refuse(RefuseReason reason) implements ToolDecision {
    }

    /** Do not run it; the model gets the problems and may call again. */
    record FixParams(List<ParamValidator.Problem> problems) implements ToolDecision {

        public FixParams {
            problems = List.copyOf(problems);
        }
    }

    /** Do not run it: a tool that spends credit needs an estimate first. */
    record EstimateRequired() implements ToolDecision {
    }

    /** Run it, then stop calling tools: the effect waits for the member's approval on the card it stores. */
    record Pause() implements ToolDecision {
    }

    /** Run it. */
    record Run() implements ToolDecision {
    }

    /** The word this decision goes by in the {@code chat.tool} log line. */
    default String outcome() {
        return switch (this) {
            case Refuse refuse -> refuse.reason().name().toLowerCase(Locale.ROOT);
            case FixParams _ -> "fix_params";
            case EstimateRequired _ -> "estimate_required";
            case Pause _ -> "pause";
            case Run _ -> "run";
        };
    }
}
