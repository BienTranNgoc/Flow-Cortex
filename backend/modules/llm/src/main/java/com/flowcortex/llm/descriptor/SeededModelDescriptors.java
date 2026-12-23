package com.flowcortex.llm.descriptor;

import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.api.ModelDescriptor.Knob;
import com.flowcortex.llm.api.ModelDescriptor.Limits;
import com.flowcortex.llm.api.ModelDescriptor.Modality;
import com.flowcortex.llm.api.ModelDescriptor.Status;
import com.flowcortex.llm.api.ModelDescriptor.StructuredOutput;
import com.flowcortex.llm.api.ModelDescriptor.Thinking;
import com.flowcortex.llm.api.ModelDescriptors;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The shipped model descriptors, each value as the vendor's pages state it; a value a page
 * leaves unstated is not filled in. Pages per model: {@code https://ai.google.dev/gemini-api/docs/models/<id>}
 * plus {@code /docs/deprecations} and {@code /docs/thinking}; the thinking and sampling cells also cite
 * {@code /docs/whats-new-gemini-3.6} (3.5 Flash-Lite) and {@code /docs/whats-new-gemini-3.8} (3.8 Flash).
 * The Ollama models are the exception: their limits are operator-side values, not vendor-published ones.
 * The set is checked on construction, so an invalid edit stops the application from starting.
 */
@Component
public class SeededModelDescriptors implements ModelDescriptors {

    private static final String PROVIDER = "gemini";
    private static final List<Modality> INPUTS =
            List.of(Modality.TEXT, Modality.IMAGE, Modality.VIDEO, Modality.AUDIO, Modality.PDF);
    private static final Limits LIMITS = new Limits(1_048_576, 65_536);

    private final List<ModelDescriptor> descriptors;

    public SeededModelDescriptors() {
        List<ModelDescriptor> seeded = List.of(flashLite35(), flash38(), qwen25Local(), qwen35Local()).stream()
                .sorted(Comparator.comparing(ModelDescriptor::id))
                .toList();
        List<String> violations = DescriptorRules.violations(seeded);
        if (!violations.isEmpty()) {
            throw new IllegalStateException("Invalid model descriptors: " + String.join("; ", violations));
        }
        this.descriptors = seeded;
    }

    @Override
    public Optional<ModelDescriptor> describe(String id) {
        return descriptors.stream().filter(descriptor -> descriptor.id().equals(id)).findFirst();
    }

    @Override
    public List<ModelDescriptor> all() {
        return descriptors;
    }

    /** Thinking {@code level}; the page's temperature note says the sampling parameters are ignored. */
    private static ModelDescriptor flashLite35() {
        return new ModelDescriptor(
                "gemini-3.5-flash-lite", PROVIDER, "flash-lite", INPUTS, LIMITS, true,
                StructuredOutput.RESPONSE_SCHEMA,
                new Thinking(Knob.LEVEL, List.of("minimal", "low", "medium", "high"), "minimal"),
                false, Status.STABLE, null, null, "gemini-3.5-flash-lite:text");
    }

    /**
     * A model served by the operator's own Ollama server, free to run. Unlike the Gemini ones, its limits are
     * conservative operator-side values (the context window is set per server), not vendor-published ones.
     */
    private static ModelDescriptor qwen25Local() {
        return new ModelDescriptor(
                "ollama/qwen2.5:3b", "ollama", "qwen2.5", List.of(Modality.TEXT), new Limits(32_768, 8_192), false,
                StructuredOutput.RESPONSE_SCHEMA, new Thinking(Knob.NONE, List.of(), null),
                true, Status.STABLE, null, null, null);
    }

    /**
     * The shipped default for every text call. Its context is the one the compose file gives the server
     * ({@code OLLAMA_CONTEXT_LENGTH}), and every request turns its thinking off, so it has no thinking knob.
     */
    private static ModelDescriptor qwen35Local() {
        return new ModelDescriptor(
                "ollama/qwen3.5:4b", "ollama", "qwen3.5", List.of(Modality.TEXT, Modality.IMAGE),
                new Limits(16_384, 8_192), true, StructuredOutput.RESPONSE_SCHEMA,
                new Thinking(Knob.NONE, List.of(), null), true, Status.STABLE, null, null, null);
    }

    /** Thinking {@code level}; {@code minimal} is rejected by the vendor, so it is not an admissible value. */
    private static ModelDescriptor flash38() {
        return new ModelDescriptor(
                "gemini-3.8-flash", PROVIDER, "flash", INPUTS, LIMITS, true,
                StructuredOutput.RESPONSE_SCHEMA,
                new Thinking(Knob.LEVEL, List.of("low", "medium", "high"), "medium"),
                false, Status.STABLE, null, null, "gemini-3.8-flash:text");
    }
}
