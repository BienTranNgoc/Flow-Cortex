package com.flowcortex.chat.tools;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmTurn;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tool loop of one turn: ask the model, decide and run the calls it made, replay them as turns and ask again.
 * At most {@code maxRounds} rounds of calls are run; when the model asks for more after that, the turn ends with
 * the text streamed so far instead of another request. A call that needs the member's approval stores its card and
 * ends the turn: the model is not asked again, since the effect waits for the member's click.
 */
public final class ToolRounds {

    private static final Logger LOG = LoggerFactory.getLogger(ToolRounds.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int LOGGED_NAME_CHARS = 64;

    private ToolRounds() {
    }

    /**
     * @param outcome the round that ended the turn; a {@code Finished} carries the tokens of every round and no
     *        pending calls
     * @param limitReached the model still asked for tools after the last allowed round
     * @param cardProposed some call of the turn put a confirm card in the thread
     * @param failure the error code of a turn a tool failed, or null
     */
    public record Result(LlmChatOutcome outcome, boolean limitReached, boolean cardProposed, String failure) {

        Result(LlmChatOutcome outcome, boolean limitReached, boolean cardProposed) {
            this(outcome, limitReached, cardProposed, null);
        }
    }

    /**
     * {@code onRound} runs after each round of tool calls, before the next request. Each call is decided by the
     * {@code decider} first: a call it refuses, finds invalid or cannot allow is not run, and the model gets the
     * reason as the call's result while the turn goes on.
     */
    public static Result run(LlmChatClient llm, LlmChatRequest first, ChatTools tools, ToolDecider decider,
            ChatSurface surface, ToolContext context, LlmChatListener listener, int maxRounds, Runnable onRound) {
        List<LlmTurn> turns = new ArrayList<>(first.turns());
        LlmChatRequest request = first;
        ToolTurnState state = new ToolTurnState();
        int rounds = 0;
        int inputTokens = 0;
        int outputTokens = 0;
        boolean cardProposed = false;
        while (true) {
            LlmChatOutcome outcome = llm.stream(request, listener);
            if (!(outcome instanceof LlmChatOutcome.Finished finished)) {
                return new Result(outcome, false, cardProposed);
            }
            inputTokens += finished.inputTokens();
            outputTokens += finished.outputTokens();
            LlmChatOutcome.Finished total = new LlmChatOutcome.Finished(finished.model(), inputTokens,
                    outputTokens, List.of());
            if (finished.toolCalls().isEmpty()) {
                return new Result(total, false, cardProposed);
            }
            if (rounds == maxRounds) {
                return new Result(total, true, cardProposed);
            }
            if (listener.cancelled()) {
                return new Result(new LlmChatOutcome.Cancelled(), false, cardProposed);
            }
            rounds++;
            boolean paused = false;
            for (LlmChatOutcome.ToolCall call : finished.toolCalls()) {
                if (paused) {
                    // The turn waits for the member's click: no other call of it runs.
                    log(surface, "paused", call.name());
                    ToolResult skipped = error("turn-paused-for-approval", shown(call.name()));
                    turns.add(new LlmTurn.FunctionCall(call.name(), call.argsJson(), call.providerState()));
                    turns.add(new LlmTurn.FunctionResult(call.name(), skipped.json()));
                    continue;
                }
                Handled handled = handle(tools, decider, surface, context, state, call);
                cardProposed |= handled.result().cardProposed();
                paused |= handled.paused();
                turns.add(new LlmTurn.FunctionCall(call.name(), call.argsJson(), call.providerState()));
                turns.add(new LlmTurn.FunctionResult(call.name(), handled.result().json()));
                ToolResult.Ending ending = handled.result().ending();
                if (ending == ToolResult.Ending.STOPPED
                        || (ending == ToolResult.Ending.DRAFT_FAILED && listener.cancelled())) {
                    return new Result(new LlmChatOutcome.Cancelled(), false, cardProposed);
                }
                if (ending == ToolResult.Ending.DRAFT_FAILED) {
                    return new Result(total, false, cardProposed, ScriptTool.FAILURE);
                }
            }
            if (paused) {
                return new Result(total, false, cardProposed);
            }
            onRound.run();
            request = new LlmChatRequest(first.model(), first.systemInstruction(), turns, first.tools(),
                    first.temperature(), first.maxOutputTokens(), first.language(), first.thinkingBudget());
        }
    }

    private record Handled(ToolResult result, boolean paused) {
    }

    private static Handled handle(ChatTools tools, ToolDecider decider, ChatSurface surface, ToolContext context,
            ToolTurnState state, LlmChatOutcome.ToolCall call) {
        String name = call.name();
        if (!state.admit()) {
            log(surface, "limit", name);
            return answered(error("tool-call-limit", null));
        }
        // shortcut: no production tool is SPEND, so no call ever has an estimate; model-callable SPEND tools
        // arrive with their estimate source in a later slice.
        ToolDecision decision = decider.decide(surface, name, call.argsJson(), false, state.invalidCalls(name));
        // One log line per call: the decision, unless a guard answers the call instead.
        ToolResult earlier = decision instanceof ToolDecision.Run || decision instanceof ToolDecision.Pause
                ? state.earlier(name, call.argsJson()) : null;
        if (earlier != null) {
            log(surface, "cached", name);
            return answered(replayed(earlier));
        }
        boolean secondApproval = decision instanceof ToolDecision.Pause && state.approvalTaken();
        log(surface, secondApproval ? "one_approval" : decision.outcome(), name);
        return switch (decision) {
            case ToolDecision.Refuse refuse -> answered(refuse.reason() == ToolDecision.RefuseReason.TOO_MANY_INVALID
                    ? error("too-many-invalid-calls", shown(name)) : error("tool-not-allowed", shown(name)));
            case ToolDecision.FixParams fix -> {
                state.recordInvalid(name);
                yield answered(invalidArguments(name, fix));
            }
            case ToolDecision.EstimateRequired _ -> answered(error("estimate-required", shown(name)));
            case ToolDecision.Pause _ -> {
                if (secondApproval) {
                    yield answered(error("one-approval-per-turn", null));
                }
                ToolResult result = tools.call(context, name, call.argsJson());
                state.remember(name, call.argsJson(), result);
                if (result.cardProposed()) {
                    state.takeApproval();
                }
                yield new Handled(result, result.cardProposed());
            }
            case ToolDecision.Run _ -> {
                ToolResult result = tools.call(context, name, call.argsJson());
                state.remember(name, call.argsJson(), result);
                yield new Handled(result, false);
            }
        };
    }

    private static Handled answered(ToolResult result) {
        return new Handled(result, false);
    }

    /** The earlier result again; the card it may have stored is already counted. */
    private static ToolResult replayed(ToolResult earlier) {
        return new ToolResult(earlier.json(), false);
    }

    private static ToolResult error(String code, String tool) {
        ObjectNode result = JSON.createObjectNode();
        result.put("error", code);
        if (tool != null) {
            result.put("tool", tool);
        }
        return new ToolResult(result.toString(), false);
    }

    private static String shown(String name) {
        return name == null ? "" : name;
    }

    private static ToolResult invalidArguments(String name, ToolDecision.FixParams fix) {
        ObjectNode result = JSON.createObjectNode();
        result.put("error", "invalid-arguments");
        result.put("tool", shown(name));
        ArrayNode problems = result.putArray("problems");
        fix.problems().forEach(problem -> {
            ObjectNode item = problems.addObject();
            item.put("path", problem.path());
            item.put("message", problem.message());
        });
        return new ToolResult(result.toString(), false);
    }

    private static void log(ChatSurface surface, String outcome, String name) {
        // The name is model-supplied: drop line breaks before it reaches the log, and cap its length.
        String logged = shown(name).replaceAll("[\\r\\n]", "_");
        LOG.info("chat.tool outcome={} surface={} tool={}", outcome, surface,
                logged.length() > LOGGED_NAME_CHARS ? logged.substring(0, LOGGED_NAME_CHARS) : logged);
    }
}
