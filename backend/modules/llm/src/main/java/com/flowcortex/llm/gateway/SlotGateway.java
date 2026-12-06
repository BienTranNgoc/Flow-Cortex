package com.flowcortex.llm.gateway;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gateway.ChainPolicy.Mode;
import com.flowcortex.llm.gateway.ChainPolicy.Verdict;
import com.flowcortex.llm.gateway.ModelPort.JsonAttempt;
import com.flowcortex.llm.gateway.SlotChainResolver.Resolution;
import com.flowcortex.llm.gemini.GeminiSchemaCompat;
import com.flowcortex.llm.gemini.GeminiSlotProperties;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import io.micrometer.observation.Observation;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link LlmSlots} over a {@link ModelPort}: walks a slot's models, less those the registry switched
 * off, as {@link ChainPolicy} says, one request per attempt. An interrupt ends the call with an
 * {@link IllegalStateException} before the policy is asked, so an interrupted attempt never becomes a
 * move to the next model.
 */
public final class SlotGateway implements LlmSlots {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Waits between attempts; tests replace it so they do not sleep. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration wait) throws InterruptedException;
    }

    private record Chained<T>(T result, Kind failure) {
    }

    @FunctionalInterface
    private interface Sender<T> {
        AttemptResult<T> send(String model);
    }

    private final GeminiSlotProperties slots;

    private final ModelPort port;

    private final Sleeper sleeper;

    private final SlotTelemetry telemetry;

    private final Function<Collection<String>, Map<String, Boolean>> activity;

    /** @param activity the registry's active flag by model id, for the ids that have an entry */
    public SlotGateway(GeminiSlotProperties slots, ModelPort port, Sleeper sleeper, SlotTelemetry telemetry,
            Function<Collection<String>, Map<String, Boolean>> activity) {
        this.slots = slots;
        this.port = port;
        this.sleeper = sleeper;
        this.telemetry = telemetry;
        this.activity = activity;
    }

    @Override
    public LlmJsonResult generateJson(LlmSlotRequest request) {
        String slotName = request.slot();
        Slot slot = slots.slot(slotName);
        JsonNode schema = checkedSchema(request.responseSchemaJson());
        if (!port.keyed()) {
            return new LlmJsonResult.Failed(missingKey(slotName, slot));
        }
        Chained<LlmJsonResult> chained = run(slotName, slot, Mode.JSON,
                model -> port.sendJson(new JsonAttempt(slotName, model, request, schema, slot)));
        return chained.result() != null ? chained.result() : new LlmJsonResult.Failed(chained.failure());
    }

    @Override
    public LlmSpeechResult speak(String slotName, String text, String voice) {
        Slot slot = slots.slot(slotName);
        if (text == null || text.isBlank() || voice == null || voice.isBlank()) {
            throw new IllegalArgumentException("text and voice must not be blank");
        }
        if (!port.keyed()) {
            return new LlmSpeechResult.Failed(missingKey(slotName, slot));
        }
        Chained<LlmSpeechResult> chained = run(slotName, slot, Mode.SPEECH,
                model -> port.sendSpeech(slotName, model, text, voice));
        return chained.result() != null ? chained.result() : new LlmSpeechResult.Failed(chained.failure());
    }

    @Override
    public Duration jsonWorstCase(String slot) {
        return slots.slot(slot).jsonWorstCase();
    }

    @Override
    public Duration speechWorstCase(String slot) {
        return slots.slot(slot).speechWorstCase();
    }

    @Override
    public boolean configured() {
        return port.keyed();
    }

    private Kind missingKey(String slotName, Slot slot) {
        telemetry.record(slotName, slot.models().getFirst(), 1, "config_error", 0, 0, " reason=missing_api_key");
        return Kind.REJECTED;
    }

    private <T> Chained<T> run(String slotName, Slot slot, Mode mode, Sender<T> sender) {
        boolean quotaRemembered = false;
        Kind last = Kind.UPSTREAM;
        Resolution resolution = SlotChainResolver.resolve(slot.models(), () -> activity.apply(slot.models()));
        resolution.skipped().forEach(model -> telemetry.skipped(slotName, model));
        if (resolution.degradedReason() != null) {
            telemetry.degraded(slotName, resolution.degradedReason());
        }
        List<String> models = resolution.models();
        for (int index = 0; index < models.size(); index++) {
            String model = models.get(index);
            int attempts = ChainPolicy.attemptsFor(mode, index, slot.attempts());
            for (int attempt = 1; attempt <= attempts; attempt++) {
                Observation observation = telemetry.start(slotName, model, attempt);
                long started = System.nanoTime();
                AttemptResult<T> sent;
                try (Observation.Scope ignored = observation.openScope()) {
                    sent = sender.send(model);
                }
                telemetry.finish(observation, slotName, model, attempt, sent.outcome(), sent.status(), started,
                        sent.detail());
                if (sent.interrupted()) {
                    throw interrupted(model, null);
                }
                Kind failure = sent.failure();
                if (failure == null) {
                    return new Chained<>(sent.result(), null);
                }
                last = failure;
                quotaRemembered |= failure == Kind.QUOTA_EXCEEDED;
                Verdict verdict = ChainPolicy.next(mode, attempt, attempts, failure);
                if (verdict == Verdict.STOP) {
                    return new Chained<>(null, ChainPolicy.finalKind(failure, quotaRemembered));
                }
                if (verdict == Verdict.NEXT_MODEL) {
                    break;
                }
                pause(slot.retryWaits().get(attempt - 1), model);
            }
        }
        return new Chained<>(null, ChainPolicy.finalKind(last, quotaRemembered));
    }

    private void pause(Duration wait, String model) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw interrupted(model, ex);
        }
    }

    /** The backend is stopping the call, not the provider failing it, so this carries no provider code. */
    private static IllegalStateException interrupted(String model, InterruptedException cause) {
        return new IllegalStateException("Interrupted while calling " + model, cause);
    }

    /** The parsed schema, or {@code null} for none; a schema Gemini would answer with a 400 is refused here. */
    private static JsonNode checkedSchema(String responseSchemaJson) {
        if (responseSchemaJson == null) {
            return null;
        }
        JsonNode schema;
        try {
            schema = JSON.readTree(responseSchemaJson);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("responseSchemaJson is not valid JSON", ex);
        }
        List<String> violations = GeminiSchemaCompat.violations(schema);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("responseSchemaJson would be refused by Gemini: "
                    + String.join("; ", violations));
        }
        return schema;
    }
}
