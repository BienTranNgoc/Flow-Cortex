package com.flowcortex.chat.turn;

import com.flowcortex.llm.api.LlmChatClient;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tries configured chat models in order for one turn, falling back only when a model fails before
 * emitting any text or tool call. Once a model succeeds, later tool rounds of the same turn prefer it.
 */
final class FallbackChatClient implements LlmChatClient {

    private static final Logger LOG = LoggerFactory.getLogger(FallbackChatClient.class);

    private final LlmChatClient delegate;
    private final List<String> models;
    private String preferredModel;

    FallbackChatClient(LlmChatClient delegate, List<String> models) {
        this.delegate = delegate;
        this.models = List.copyOf(models);
    }

    @Override
    public LlmChatOutcome stream(LlmChatRequest request, LlmChatListener listener) {
        List<String> candidates = orderedCandidates();
        for (int i = 0; i < candidates.size(); i++) {
            String candidate = candidates.get(i);
            TrackingListener tracking = new TrackingListener(listener);
            LlmChatOutcome outcome = delegate.stream(withModel(request, candidate), tracking);
            if (outcome instanceof LlmChatOutcome.Finished || outcome instanceof LlmChatOutcome.Truncated) {
                preferredModel = candidate;
                return outcome;
            }
            if (!(outcome instanceof LlmChatOutcome.Failed failed)
                    || tracking.emitted
                    || listener.cancelled()
                    || i == candidates.size() - 1) {
                return outcome;
            }
            LOG.warn("chat.turn.fallback from={} to={} reason={}", candidate, candidates.get(i + 1), failed.kind());
        }
        throw new IllegalStateException("models must not be empty");
    }

    private List<String> orderedCandidates() {
        if (preferredModel == null || preferredModel.equals(models.getFirst())) {
            return models;
        }
        List<String> ordered = new ArrayList<>(models.size());
        ordered.add(preferredModel);
        for (String model : models) {
            if (!model.equals(preferredModel)) {
                ordered.add(model);
            }
        }
        return ordered;
    }

    private static LlmChatRequest withModel(LlmChatRequest request, String model) {
        if (model.equals(request.model())) {
            return request;
        }
        return new LlmChatRequest(model, request.systemInstruction(), request.turns(), request.tools(),
                request.temperature(), request.maxOutputTokens(), request.language(), request.thinkingBudget());
    }

    private static final class TrackingListener implements LlmChatListener {

        private final LlmChatListener delegate;
        private boolean emitted;

        private TrackingListener(LlmChatListener delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onText(String chunk) {
            emitted = true;
            delegate.onText(chunk);
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
            emitted = true;
            delegate.onToolCall(name, argsJson, providerState);
        }

        @Override
        public boolean cancelled() {
            return delegate.cancelled();
        }
    }
}
