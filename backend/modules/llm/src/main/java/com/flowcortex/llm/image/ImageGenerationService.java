package com.flowcortex.llm.image;

import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageModelAdapter;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageOutcome.Failed;
import com.flowcortex.llm.api.image.ImageOutcome.Reason;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.llm.api.image.ImageRequestCheck;
import com.flowcortex.llm.registry.RegisteredProvider;
import com.flowcortex.llm.registry.RegisteredProvider.ConfigStatus;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Sends each image request to the one adapter that owns its model key. A request is refused before any adapter
 * runs when the key is unknown, a parameter is outside the model's facts, or the provider lacks its settings.
 */
public final class ImageGenerationService implements ImageGeneration {

    private final Map<String, ImageModelAdapter> adapterByModel;
    private final Map<String, RegisteredProvider> providerByKey;
    private final Duration deadline;

    /** @param deadline the one deadline every adapter was built with: the longest a {@link #generate} can take */
    public ImageGenerationService(List<ImageModelAdapter> adapters, List<RegisteredProvider> providers,
            Duration deadline) {
        this.deadline = deadline;
        Map<String, RegisteredProvider> byKey = new HashMap<>();
        providers.forEach(provider -> byKey.put(provider.key(), provider));
        Map<String, ImageModelAdapter> byModel = new HashMap<>();
        for (ImageModelAdapter adapter : adapters) {
            if (!byKey.containsKey(adapter.providerKey())) {
                throw new IllegalStateException("Image adapter for provider " + adapter.providerKey()
                        + " has no registered provider");
            }
            for (String modelKey : adapter.modelKeys()) {
                ImageModelAdapter previous = byModel.putIfAbsent(modelKey, adapter);
                if (previous != null) {
                    throw new IllegalStateException("Image model " + modelKey + " is claimed by both "
                            + previous.providerKey() + " and " + adapter.providerKey());
                }
            }
        }
        this.adapterByModel = Map.copyOf(byModel);
        this.providerByKey = Map.copyOf(byKey);
    }

    @Override
    public Optional<String> providerOf(String modelKey) {
        return modelKey == null ? Optional.empty()
                : Optional.ofNullable(adapterByModel.get(modelKey)).map(ImageModelAdapter::providerKey);
    }

    @Override
    public Duration worstCase() {
        return deadline;
    }

    @Override
    public ImageOutcome generate(String modelKey, ImageRequest request) {
        ImageModelAdapter adapter = modelKey == null ? null : adapterByModel.get(modelKey);
        if (adapter == null) {
            return invalid("unknown model " + modelKey);
        }
        Optional<ImageModelFacts> facts = ImageModelFacts.forModel(modelKey);
        if (facts.isEmpty()) {
            return invalid("no parameter facts for model " + modelKey);
        }
        Optional<String> refused = ImageRequestCheck.check(facts.get(), request);
        if (refused.isPresent()) {
            return invalid("parameter " + refused.get() + " is not accepted by " + modelKey);
        }
        ConfigStatus status = providerByKey.get(adapter.providerKey()).configStatus();
        if (!status.configured()) {
            return new Failed(Reason.NOT_CONFIGURED, null,
                    adapter.providerKey() + " is missing " + String.join(", ", status.missingSettings()));
        }
        return adapter.generate(modelKey, request, facts.get());
    }

    private static Failed invalid(String detail) {
        return new Failed(Reason.INVALID_REQUEST, null, detail);
    }
}
