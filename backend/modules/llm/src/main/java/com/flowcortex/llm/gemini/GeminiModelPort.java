package com.flowcortex.llm.gemini;

import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmJsonResult.Kind;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSpeechResult;
import com.flowcortex.llm.gateway.AttemptResult;
import com.flowcortex.llm.gateway.ModelPort;
import com.flowcortex.llm.gateway.OutputTokenPolicy;
import com.flowcortex.llm.gemini.GeminiAttempts.Attempt;
import com.flowcortex.llm.gemini.GeminiAttempts.Interpreted;
import com.flowcortex.llm.gemini.GeminiSlotProperties.Slot;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** {@link ModelPort} over Gemini: one request per call through {@link GeminiAttempts}, on the slot's own client. */
public final class GeminiModelPort implements ModelPort {

    private final GeminiProperties properties;

    private final GeminiSlotProperties slots;

    private final Map<String, RestClient> clients = new HashMap<>();

    /** @param clientFor the client for a slot's call timeout, built once per slot */
    public GeminiModelPort(GeminiProperties properties, GeminiSlotProperties slots,
            Function<Duration, RestClient> clientFor) {
        this.properties = properties;
        this.slots = slots;
        slots.slots().forEach((name, slot) -> clients.put(name, clientFor.apply(slot.callTimeout())));
    }

    @Override
    public boolean keyed() {
        return properties.hasApiKey();
    }

    @Override
    public AttemptResult<LlmJsonResult> sendJson(JsonAttempt attempt) {
        Slot slot = attempt.settings();
        String model = attempt.model();
        String threshold = slot.thresholdOr(slots.safetyThreshold());
        byte[] body = GeminiAttempts.JSON
                .writeValueAsBytes(jsonBody(attempt.request(), attempt.schema(), slot, model, threshold));
        Attempt sent = GeminiAttempts.send(clients.get(attempt.slot()), properties.apiKey(), body,
                properties.endpoint() + "/models/{model}:generateContent", model);
        if (!sent.ok()) {
            return notAnswered(sent);
        }
        Interpreted interpreted = GeminiAttempts.interpretSlotJson(model, sent.body());
        if (interpreted.unparsed() != null) {
            return AttemptResult.unparsed(interpreted.unparsed(), sent.status(), interpreted.detail());
        }
        Kind failure = interpreted.result() instanceof LlmJsonResult.Failed failed ? failed.kind() : null;
        return AttemptResult.read(interpreted.result(), failure, sent.status(), interpreted.outcome(),
                interpreted.detail());
    }

    @Override
    public AttemptResult<LlmSpeechResult> sendSpeech(String slot, String model, String text, String voice) {
        Attempt sent = GeminiAttempts.send(clients.get(slot), properties.apiKey(), speechBody(model, text, voice),
                properties.endpoint() + "/interactions");
        return sent.ok() ? readSpeech(model, sent) : notAnswered(sent);
    }

    private static <T> AttemptResult<T> notAnswered(Attempt sent) {
        String outcome = sent.interrupted() ? "interrupted" : GeminiAttempts.outcome(sent.kind());
        String detail = sent.error() == null ? "" : " error=" + sent.error();
        return AttemptResult.failed(sent.kind(), sent.status(), outcome, detail, sent.interrupted());
    }

    private static ObjectNode jsonBody(LlmSlotRequest request, JsonNode schema, Slot slot, String model,
            String threshold) {
        ObjectNode body = GeminiAttempts.JSON.createObjectNode();
        if (request.systemInstruction() != null) {
            body.putObject("systemInstruction").putArray("parts").addObject()
                    .put("text", request.systemInstruction());
        }
        var parts = body.putArray("contents").addObject().putArray("parts");
        parts.addObject().put("text", request.userText());
        for (var image : request.images()) {
            parts.addObject().put("text", image.label());
            parts.addObject().putObject("inlineData").put("mimeType", image.mimeType())
                    .put("data", Base64.getEncoder().encodeToString(image.bytes()));
        }
        ObjectNode generation = body.putObject("generationConfig");
        generation.put("responseMimeType", "application/json");
        if (schema != null) {
            generation.set("responseSchema", schema);
        }
        if (request.temperature() != null) {
            generation.put("temperature", request.temperature());
        }
        generation.put("maxOutputTokens", OutputTokenPolicy.jsonCap(model));
        GeminiThinkingFloor.thinkingConfig(slot.thinkingMode(), model)
                .ifPresent(thinking -> generation.set("thinkingConfig", thinking));
        body.set("safetySettings", GeminiSafety.settings(threshold));
        return body;
    }

    private static byte[] speechBody(String model, String text, String voice) {
        ObjectNode body = GeminiAttempts.JSON.createObjectNode();
        body.put("model", model);
        body.put("input", text);
        body.putObject("generation_config").putArray("speech_config").addObject().put("voice", voice);
        return GeminiAttempts.JSON.writeValueAsBytes(body);
    }

    /** The first audio part of a 200 answer; an answer without decodable audio is unusable. */
    private static AttemptResult<LlmSpeechResult> readSpeech(String model, Attempt sent) {
        JsonNode root;
        try {
            root = GeminiAttempts.JSON.readTree(sent.body());
        } catch (JacksonException ex) {
            return unusable(sent.status());
        }
        for (JsonNode step : root.path("steps")) {
            for (JsonNode content : step.path("content")) {
                if (content.path("data").isString()) {
                    try {
                        byte[] wav = Base64.getDecoder().decode(content.path("data").asString());
                        return AttemptResult.read(new LlmSpeechResult.Spoken(wav, model), null, sent.status(),
                                "answered", "");
                    } catch (IllegalArgumentException ex) {
                        return unusable(sent.status());
                    }
                }
            }
        }
        return unusable(sent.status());
    }

    private static AttemptResult<LlmSpeechResult> unusable(int status) {
        return AttemptResult.read(null, Kind.UNUSABLE, status, "unusable", " error=no_audio");
    }
}
