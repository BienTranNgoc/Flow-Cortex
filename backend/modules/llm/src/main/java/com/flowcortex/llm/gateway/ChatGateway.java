package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmChatTurn;
import com.flowcortex.llm.api.LlmChats;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.cooldown.CooldownGate;
import com.flowcortex.llm.gateway.ChainPolicy.Mode;
import com.flowcortex.llm.gateway.ChainPolicy.Verdict;
import com.flowcortex.llm.gateway.SlotChainResolver.Resolution;
import com.flowcortex.llm.gateway.SlotGateway.Sleeper;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The streaming side of the gateway: walks the chat's chain with the registry filter, the {@link ChainPolicy} and
 * the shared cooldown the slots use. Unlike a slot call, a round that has streamed anything is never asked again,
 * as the member already saw it.
 */
public final class ChatGateway implements LlmChats {

    /** The slot name the chat's chain is stored and counted under. */
    public static final String SLOT = "chat";

    /** The chosen chain could not be read; the default model is asked. */
    static final String CHAIN_UNREADABLE = "chain_unreadable";

    private final LlmChatClient client;

    private final Supplier<List<String>> chosen;

    private final Predicate<String> keyed;

    private final Function<Collection<String>, Map<String, Boolean>> activity;

    private final CooldownGate cooldown;

    private final ChatChainProperties settings;

    private final Sleeper sleeper;

    private final SlotTelemetry telemetry;

    /**
     * @param chosen the chain an admin set, empty for none; read once per turn
     * @param keyed whether the model's provider is configured
     * @param activity the registry's active flag by model id, for the ids that have an entry
     */
    public ChatGateway(LlmChatClient client, Supplier<List<String>> chosen, Predicate<String> keyed,
            Function<Collection<String>, Map<String, Boolean>> activity, CooldownGate cooldown,
            ChatChainProperties settings, Sleeper sleeper, SlotTelemetry telemetry) {
        this.client = client;
        this.chosen = chosen;
        this.keyed = keyed;
        this.activity = activity;
        this.cooldown = cooldown;
        this.settings = settings;
        this.sleeper = sleeper;
        this.telemetry = telemetry;
    }

    @Override
    public LlmChatTurn open() {
        return new Turn();
    }

    /** The models to walk; never empty, so a turn no provider can serve still fails with its client's code. */
    private List<String> chain(String defaultModel) {
        List<String> models;
        try {
            models = chosen.get();
        } catch (RuntimeException ex) {
            telemetry.degraded(SLOT, CHAIN_UNREADABLE);
            models = List.of();
        }
        if (models.isEmpty()) {
            models = Arrays.stream(defaultModel.split(",")).map(String::trim).filter(id -> !id.isEmpty())
                    .distinct().toList();
        }
        if (models.isEmpty()) {
            models = List.of(defaultModel);
        }
        List<String> ready = models.stream().filter(keyed).toList();
        List<String> candidates = ready.isEmpty() ? models : ready;
        Resolution resolution = SlotChainResolver.resolve(candidates, () -> activity.apply(candidates));
        resolution.skipped().forEach(model -> telemetry.skipped(SLOT, model));
        if (resolution.degradedReason() != null) {
            telemetry.degraded(SLOT, resolution.degradedReason());
        }
        return resolution.models();
    }

    private static String reason(LlmChatOutcome.Failed failed) {
        return failed.kind().name().toLowerCase(Locale.ROOT);
    }

    /** An error status is a refusal, which is not billed; a stream that broke or timed out may have been. */
    private static boolean mayHaveUsedTokens(LlmChatOutcome.Failed failed) {
        return failed.usage() != null || failed.status() == 0 && switch (failed.kind()) {
            case TIMEOUT, UPSTREAM, UNUSABLE -> true;
            case UNREACHABLE, QUOTA_EXCEEDED, REJECTED -> false;
        };
    }

    private final class Turn implements LlmChatTurn {

        private List<String> models;

        private Set<String> cooling = Set.of();

        private String asked;

        private boolean abandonedUsage;

        @Override
        public String model() {
            return asked;
        }

        @Override
        public boolean abandonedUsage() {
            return abandonedUsage;
        }

        @Override
        public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
            if (listener.cancelled()) {
                return new LlmChatOutcome.Cancelled();
            }
            if (models == null) {
                models = chain(request.model());
                cooling = models.size() > 1 ? cooldown.coolingAmong(models) : Set.of();
            }
            Heard heard = new Heard(listener);
            LlmChatOutcome.Failed last = null;
            boolean quotaRemembered = false;
            for (int index = 0; index < models.size(); index++) {
                String model = models.get(index);
                boolean hasNext = index < models.size() - 1;
                if (hasNext && cooling.contains(model)) {
                    telemetry.cooldownSkipped(SLOT, model);
                    continue;
                }
                LlmChatOutcome outcome = ask(model, request, heard);
                if (!(outcome instanceof LlmChatOutcome.Failed failed)) {
                    models = List.of(model);
                    return outcome;
                }
                if (heard.anything || Thread.currentThread().isInterrupted()) {
                    return failed;
                }
                last = failed;
                quotaRemembered |= failed.kind() == Kind.QUOTA_EXCEEDED;
                if (hasNext) {
                    if (listener.cancelled()) {
                        return new LlmChatOutcome.Cancelled(failed.usage());
                    }
                    abandonedUsage |= mayHaveUsedTokens(failed);
                    telemetry.chatFallback(SLOT, model, reason(failed));
                }
            }
            return new LlmChatOutcome.Failed(ChainPolicy.finalKind(last.kind(), quotaRemembered), last.status(),
                    last.usage());
        }

        /** One model's attempts; a {@code Failed} means it has none left or must not be asked again. */
        private LlmChatOutcome ask(String model, LlmChatRequest request, Heard heard) {
            asked = model;
            int attempts = ChainPolicy.attemptsFor(Mode.CHAT, 0, settings.attempts());
            for (int attempt = 1;; attempt++) {
                LlmChatOutcome outcome = client.stream(request.withModel(model), heard);
                if (!(outcome instanceof LlmChatOutcome.Failed failed) || Thread.currentThread().isInterrupted()) {
                    return outcome;
                }
                if (ChainPolicy.modelFault(failed.kind(), failed.status())) {
                    cooldown.recordFailure(model, ModelVendor.of(model), reason(failed));
                }
                Verdict verdict = ChainPolicy.next(Mode.CHAT, attempt, attempts, failed.kind());
                if (heard.anything || verdict != Verdict.RETRY_AFTER_WAIT
                        || !paused(settings.retryWaits().get(attempt - 1))) {
                    return failed;
                }
                if (heard.cancelled()) {
                    return new LlmChatOutcome.Cancelled(failed.usage());
                }
                abandonedUsage |= mayHaveUsedTokens(failed);
            }
        }

        /** False when the thread was interrupted during the wait; the interrupt flag is set again. */
        private boolean paused(Duration wait) {
            try {
                sleeper.sleep(wait);
                return true;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** Passes everything on and remembers whether the round has given the caller any text or tool call. */
    private static final class Heard implements LlmChatListener {

        private final LlmChatListener listener;

        private boolean anything;

        Heard(LlmChatListener listener) {
            this.listener = listener;
        }

        @Override
        public void onText(String chunk) {
            anything = true;
            listener.onText(chunk);
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
            anything = true;
            listener.onToolCall(name, argsJson, providerState);
        }

        @Override
        public boolean cancelled() {
            return listener.cancelled();
        }
    }
}
