package com.flowcortex.chat.tools;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmTurn;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tool loop of one turn: ask the model, run the calls it made, replay them as turns and ask again. At most
 * {@code maxRounds} rounds of calls are run; when the model asks for more after that, the turn ends with the text
 * streamed so far instead of another request.
 */
public final class ToolRounds {

    private static final Logger LOG = LoggerFactory.getLogger(ToolRounds.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int LOGGED_NAME_CHARS = 64;

    private ToolRounds() {
    }

    private static ToolResult refused(ChatSurface surface, String name, ToolPolicy.Decision decision) {
        String shown = name == null ? "" : name;
        // The name is model-supplied: drop line breaks before it reaches the log, and cap its length.
        String logged = shown.replaceAll("[\\r\\n]", "_");
        LOG.info("chat.tool outcome={} surface={} tool={}", decision.name().toLowerCase(Locale.ROOT), surface,
                logged.length() > LOGGED_NAME_CHARS ? logged.substring(0, LOGGED_NAME_CHARS) : logged);
        ObjectNode result = JSON.createObjectNode();
        result.put("error", "tool-not-allowed");
        result.put("tool", shown);
        return new ToolResult(result.toString(), false);
    }

    /**
     * @param outcome the round that ended the turn; a {@code Finished} carries the tokens of every round and no
     *        pending calls
     * @param limitReached the model still asked for tools after the last allowed round
     * @param cardProposed some call of the turn put a confirm card in the thread
     */
    public record Result(LlmChatOutcome outcome, boolean limitReached, boolean cardProposed) {
    }

    /**
     * {@code onRound} runs after each round of tool calls, before the next request. A call the {@code policy} does
     * not allow on {@code surface} is not run: the model gets a {@code tool-not-allowed} result and the turn goes on.
     */
    public static Result run(LlmChatClient llm, LlmChatRequest first, ChatTools tools, ToolPolicy policy,
            ChatSurface surface, ToolContext context, LlmChatListener listener, int maxRounds, Runnable onRound) {
        List<LlmTurn> turns = new ArrayList<>(first.turns());
        LlmChatRequest request = first;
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
            for (LlmChatOutcome.ToolCall call : finished.toolCalls()) {
                ToolPolicy.Decision decision = policy.decide(surface, call.name());
                ToolResult result = decision == ToolPolicy.Decision.ALLOW
                        ? tools.call(context, call.name(), call.argsJson())
                        : refused(surface, call.name(), decision);
                cardProposed |= result.cardProposed();
                turns.add(new LlmTurn.FunctionCall(call.name(), call.argsJson(), call.providerState()));
                turns.add(new LlmTurn.FunctionResult(call.name(), result.json()));
            }
            onRound.run();
            request = new LlmChatRequest(first.model(), first.systemInstruction(), turns, first.tools(),
                    first.temperature(), first.maxOutputTokens(), first.language(), first.thinkingBudget());
        }
    }
}
