package com.flowcortex.llm.catalog;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.api.ModelDescriptors;
import com.flowcortex.llm.catalog.SlotChainStore.Chain;
import com.flowcortex.llm.gateway.ChatChainProperties;
import com.flowcortex.llm.gateway.ChatGateway;
import com.flowcortex.llm.gateway.ModelVendor;
import com.flowcortex.llm.registry.ModelActivity;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.web.LlmProblemException;
import com.flowcortex.shared.web.LocalizedMessage;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** The admin's view and choice of the chat's model chain; {@link ChatGateway} reads the choice at each turn. */
@Service
public class ChatChainService {

    private final SlotChainStore chains;
    private final ChatChainProperties settings;
    private final ModelDescriptors descriptors;
    private final ModelActivity activity;
    private final ProviderRegistry providers;
    private final Clock clock;

    ChatChainService(SlotChainStore chains, ChatChainProperties settings, ModelDescriptors descriptors,
            ModelActivity activity, ProviderRegistry providers, Clock clock) {
        this.chains = chains;
        this.settings = settings;
        this.descriptors = descriptors;
        this.activity = activity;
        this.providers = providers;
        this.clock = clock;
    }

    /**
     * {@code models} is empty while no chain is set, and the chat then asks {@code defaultModel}, one id or a
     * comma-separated chain.
     */
    @Schema(name = "ChatChain")
    public record ChatChainView(
            @Schema(requiredMode = RequiredMode.REQUIRED) String slot,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<String> models,
            @Schema(requiredMode = RequiredMode.REQUIRED) String defaultModel,
            @Schema(requiredMode = RequiredMode.REQUIRED) List<ChatCandidate> candidates,
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) Instant updatedAt) {
    }

    /** A model the chain may hold; {@code active} is false when the model registry switched it off. */
    @Schema(name = "ChatChainCandidate")
    public record ChatCandidate(
            @Schema(requiredMode = RequiredMode.REQUIRED) String modelKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) String providerKey,
            @Schema(requiredMode = RequiredMode.REQUIRED) AdapterStatus adapterStatus,
            @Schema(requiredMode = RequiredMode.REQUIRED) boolean active) {
    }

    public ChatChainView view() {
        List<ModelDescriptor> eligible = eligible();
        Map<String, Boolean> flags = activity.activeByModelKey(eligible.stream().map(ModelDescriptor::id).toList());
        Optional<Chain> chain = chains.find(ChatGateway.SLOT);
        return new ChatChainView(ChatGateway.SLOT, chain.map(Chain::models).orElse(List.of()),
                settings.defaultModel(),
                eligible.stream().map(model -> new ChatCandidate(model.id(), model.providerKey(),
                        AdapterReadiness.of(model.providerKey(), model.id(), providers::find),
                        !Boolean.FALSE.equals(flags.get(model.id())))).toList(),
                chain.map(Chain::updatedAt).orElse(null));
    }

    /** Sets the whole chain, first model first; an empty list goes back to the default model. */
    public ChatChainView replace(List<String> models) {
        if (models.isEmpty()) {
            chains.clear(ChatGateway.SLOT);
            return view();
        }
        List<String> eligible = eligible().stream().map(ModelDescriptor::id).toList();
        Set<String> seen = new HashSet<>();
        for (String model : models) {
            if (!eligible.contains(model)) {
                throw invalid(new LocalizedMessage("llm.field.chatModelNotEligible", model));
            }
            if (!seen.add(model)) {
                throw invalid(new LocalizedMessage("llm.field.chatModelRepeated", model));
            }
        }
        chains.save(ChatGateway.SLOT, models, clock.instant());
        return view();
    }

    /** The chat streams and calls tools, so a model needs a streaming client here and function calling. */
    private List<ModelDescriptor> eligible() {
        return descriptors.all().stream()
                .filter(model -> model.functionCalling() && ModelVendor.of(model.id()).streamsChat()
                        && model.status() != ModelDescriptor.Status.DEPRECATED)
                .toList();
    }

    private static LlmProblemException invalid(LocalizedMessage error) {
        return new LlmProblemException(HttpStatus.BAD_REQUEST, "validation-failed",
                new LocalizedMessage("problem.validationFailed")).withFieldErrors(Map.of("models", error));
    }
}
