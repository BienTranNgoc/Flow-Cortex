package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.RateQuantity;
import com.flowcortex.llm.api.image.GeneratedImage;
import com.flowcortex.llm.api.image.ImageGeneration;
import com.flowcortex.llm.api.image.ImageModelFacts;
import com.flowcortex.llm.api.image.ImageOutcome;
import com.flowcortex.llm.api.image.ImageRequest;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.media.api.MediaStoreUnavailableException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.application.provider.DubProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * {@code image.gen} — draws one to four images from a prompt, and optionally from earlier steps' images, with the
 * model its config pins, and stores them as the step's files {@code image-<n>.<ext>}. The prompt is the config's,
 * else the step's input. It runs on the provider pool: the port blocks until the vendor is done. The step's own
 * words are never logged and never put in a failure message; a failure carries one fixed sentence.
 */
@Component
class ImageGenStepExecutor implements StepExecutor {

    private static final Logger LOG = LoggerFactory.getLogger(ImageGenStepExecutor.class);
    static final String TYPE = "image.gen";
    /** Reading the references, signing and up to four writes, on top of the vendor's worst case. */
    private static final Duration MARGIN = Duration.ofMinutes(2);
    private static final String NO_PROMPT = "This step needs a description of the image";

    private final ObjectMapper json = new ObjectMapper();
    private final ImageGeneration images;
    private final MediaJobs media;
    private final ImageGenReferences references;
    private final ImageGenProperties properties;
    private final DubProperties dub;
    private final ObjectProvider<StepExecutor> executors;

    ImageGenStepExecutor(ImageGeneration images, MediaJobs media, ImageGenProperties properties, DubProperties dub,
            ObjectProvider<StepExecutor> executors) {
        this.images = images;
        this.media = media;
        this.references = new ImageGenReferences(media);
        this.properties = properties;
        this.dub = dub;
        this.executors = executors;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Pool pool() {
        return Pool.PROVIDER;
    }

    @Override
    public Duration maxRuntime() {
        return images.worstCase().plus(MARGIN);
    }

    /** The queue wait assumes every queued task runs at most its argument, so it takes the longest step sharing the pool. */
    @Override
    public Duration queueTimeout(Duration lease) {
        return lease.plus(dub.pool().queueWait(
                ConnectorCallStepExecutor.longestProviderRuntime(maxRuntime(), executors.stream())));
    }

    /** The object store is the output path, so the step runs only while the media engine is on. */
    @Override
    public boolean available() {
        return media.isEnabled();
    }

    @Override
    public LocalizedStatusException unavailableRefusal() {
        return new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE, new LocalizedMessage("media.disabled"));
    }

    @Override
    public boolean readsOutputInputs() {
        return true;
    }

    @Override
    public boolean registersStoredOutputs() {
        return true;
    }

    /** One line: the pinned model's images at its provider's rate; none when the config names no usable model. */
    @Override
    public List<RateLine> rateLines(String config) {
        ImageGenConfig parsed = ImageGenConfig.parse(config).config();
        if (parsed == null) {
            return List.of();
        }
        Optional<String> provider = images.providerOf(parsed.model());
        if (provider.isEmpty()) {
            return List.of();
        }
        long count = ImageGenRequests.effectiveCount(parsed, parsed.facts());
        return List.of(new RateLine(TYPE, PricingUnit.PER_IMAGE, provider.get(), parsed.model(), null,
                new RateQuantity(null, count, null, null, null, null, null, null, null)));
    }

    @Override
    public String execute(StepContext context) {
        if (!media.isEnabled()) {
            throw ImageGenOutcomes.mediaDisabled();
        }
        ImageGenConfig config = ImageGenConfig.parse(context.config()).config();
        if (config == null) {
            throw ImageGenOutcomes.configInvalid();
        }
        String prompt = promptOf(config, context.input());
        List<ImageRequest.ReferenceImage> referenceImages = config.referenceCount() == 0 ? List.of()
                : references.read(context.runId(), context.storedInput(), properties.maxReferenceBytes());
        ImageModelFacts facts = config.facts();
        ImageRequest request = ImageGenRequests.of(config, prompt, referenceImages);
        if (ImageGenRequests.refusal(facts, request).isPresent()) {
            LOG.info("Image step refused its settings: model={}", config.model());
            throw ImageGenOutcomes.configInvalid();
        }
        String provider = images.providerOf(config.model()).orElse(null);
        long startedAt = System.nanoTime();
        ImageOutcome outcome = images.generate(config.model(), request);
        long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
        return switch (outcome) {
            case ImageOutcome.Failed failed -> {
                LOG.info("Image step failed: model={} provider={} outcome={} durationMs={}", config.model(),
                        provider, failed.reason(), durationMs);
                throw ImageGenOutcomes.of(failed);
            }
            case ImageOutcome.Generated generated -> {
                LOG.info("Image step generated: model={} provider={} count={} durationMs={}", config.model(),
                        provider, generated.images().size(), durationMs);
                yield store(context, config, provider, ImageGenRequests.effectiveCount(config, facts), generated);
            }
        };
    }

    /** The config's prompt when it is not blank, else the trimmed input; never blank and never over the model's cap. */
    private static String promptOf(ImageGenConfig config, String input) {
        String fromConfig = config.prompt() == null ? "" : config.prompt().strip();
        String prompt = fromConfig.isEmpty() ? input == null ? "" : input.strip() : fromConfig;
        if (prompt.isEmpty() || "null".equals(prompt)) {
            throw ImageGenOutcomes.inputRejected(NO_PROMPT);
        }
        int cap = ImageGenConfig.promptCap(config.model());
        if (prompt.codePointCount(0, prompt.length()) > cap) {
            throw ImageGenOutcomes.inputRejected("The description is longer than " + cap + " characters");
        }
        return prompt;
    }

    /** Every image is checked before the first is written, so a bad one leaves nothing behind. */
    private String store(StepContext context, ImageGenConfig config, String provider, int requested,
            ImageOutcome.Generated generated) {
        List<String> mediaTypes = new ArrayList<>();
        for (GeneratedImage image : generated.images()) {
            mediaTypes.add(ImageBytes.mediaTypeOf(image.bytes()).orElseThrow(ImageGenOutcomes::responseInvalid));
        }
        List<Map<String, Object>> described = new ArrayList<>();
        for (int i = 0; i < generated.images().size(); i++) {
            String mediaType = mediaTypes.get(i);
            String name = "image-" + (i + 1) + "." + ImageBytes.extensionOf(mediaType);
            MediaOutput stored = put(context, name, mediaType, generated.images().get(i).bytes());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", stored.name());
            entry.put("mime", mediaType);
            entry.put("bytes", stored.bytes());
            described.add(entry);
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("model", config.model());
        output.put("provider", provider);
        output.put("requested", requested);
        output.put("count", described.size());
        output.put("images", described);
        try {
            return json.writeValueAsString(output);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not write the image step output", e);
        }
    }

    private MediaOutput put(StepContext context, String name, String mediaType, byte[] bytes) {
        try {
            return context.storeAttemptOutput(media, name, mediaType, bytes);
        } catch (MediaStoreUnavailableException e) {
            LOG.warn("Image step could not store a file: {}", e.getClass().getSimpleName());
            throw ImageGenOutcomes.storeUnavailable();
        }
    }
}
