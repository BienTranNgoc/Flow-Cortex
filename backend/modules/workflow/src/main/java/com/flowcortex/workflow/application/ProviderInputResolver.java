package com.flowcortex.workflow.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaJob;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.provider.ProviderInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ProviderInputResolver {

    private static final TypeReference<List<MediaJobInput>> INPUTS = new TypeReference<>() { };

    private final ObjectMapper objectMapper;

    ProviderInputResolver(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    List<ProviderInput> resolve(String capability, boolean bindsRunInputs, StepContext context,
            Map<String, Object> payload, Map<String, Object> rawInput) {
        if ("lipsync_video".equals(capability)) {
            return resolveLipsyncInputs(context, rawInput);
        }
        if (!bindsRunInputs) {
            return List.of();
        }
        if (context.config() != null && !context.config().isBlank()) {
            JsonNode tree;
            try {
                tree = objectMapper.readTree(context.config());
            } catch (JsonProcessingException e) {
                throw new StepFailedException("contract_violation", "Provider step config is not valid JSON", e);
            }
            JsonNode references = tree.get("referenceImages");
            if (references != null && !references.isNull()) {
                Object rawFirstFrame = payload != null ? payload.get("firstFrameKey") : null;
                String firstFrameKey = rawFirstFrame instanceof String s && !s.isBlank() ? s : null;
                return resolveMultipleReferences(capability, context, references, firstFrameKey);
            }
            JsonNode reference = tree.get("referenceImage");
            if (reference != null && !reference.isNull()) {
                return resolveSingleReference(context, reference);
            }
        }
        return resolveDefaultStoredInputs(capability, context);
    }

    private List<ProviderInput> resolveSingleReference(StepContext context, JsonNode reference) {
        if (!reference.isTextual() || reference.textValue().isBlank()) {
            throw new StepFailedException("contract_violation", "referenceImage must name a run input");
        }
        String key = reference.textValue();
        String runInputs = "runs/" + context.runId() + "/inputs/";
        return storedInputs(context.storedInput(), key).stream()
                .filter(input -> key.equals(input.key()) && input.bucket() != null && !input.bucket().isBlank()
                        && input.objectKey() != null && MediaJob.isBelow(runInputs, input.objectKey()))
                .findFirst()
                .map(input -> List.of(new ProviderInput(input.key(), input.bucket(), input.objectKey())))
                .orElseThrow(() -> missingImage(key, null));
    }

    private List<ProviderInput> resolveDefaultStoredInputs(String capability, StepContext context) {
        if (context.storedInput() == null || context.storedInput().isBlank()) {
            return List.of();
        }
        try {
            List<MediaJobInput> inputs = objectMapper.readValue(context.storedInput(), INPUTS);
            if (inputs.isEmpty()) {
                return List.of();
            }
            if ("generate_storyboard".equals(capability)) {
                return inputs.stream()
                        .filter(input -> input.key() != null
                                && (input.key().startsWith("image_") || "background".equals(input.key())))
                        .limit(4)
                        .map(input -> new ProviderInput(input.key(), input.bucket(), input.objectKey()))
                        .toList();
            }
            MediaJobInput first = inputs.getFirst();
            return List.of(new ProviderInput(first.key(), first.bucket(), first.objectKey()));
        } catch (JsonProcessingException e) {
            throw new StepFailedException("contract_violation",
                    "Provider image input is not a valid ordered list", e);
        }
    }

    private List<ProviderInput> resolveMultipleReferences(String capability, StepContext context,
            JsonNode references, String firstFrameKey) {
        String runScope = "runs/" + context.runId() + "/";
        List<MediaJobInput> available = storedInputs(context.storedInput(), "referenceImages").stream()
                .filter(input -> input.bucket() != null && !input.bucket().isBlank()
                        && input.objectKey() != null && MediaJob.isBelow(runScope, input.objectKey()))
                .toList();
        int maxRefs = switch (capability) {
            case "generate_keyframe" -> 5;
            case "generate_video", "generate_storyboard" -> 4;
            default -> 3;
        };
        if (references.isTextual() && "all".equals(references.textValue())) {
            List<ProviderInput> resolved;
            if (firstFrameKey != null) {
                ProviderInput requiredFirst = available.stream()
                        .filter(input -> firstFrameKey.equals(input.key()))
                        .findFirst()
                        .map(input -> new ProviderInput(input.key(), input.bucket(), input.objectKey()))
                        .orElseThrow(() -> missingImage(firstFrameKey, null));
                List<ProviderInput> combined = new ArrayList<>(maxRefs);
                combined.add(requiredFirst);
                available.stream()
                        .filter(input -> !firstFrameKey.equals(input.key()))
                        .limit(Math.max(0, maxRefs - 1))
                        .map(input -> new ProviderInput(input.key(), input.bucket(), input.objectKey()))
                        .forEach(combined::add);
                resolved = List.copyOf(combined);
            } else {
                resolved = available.stream()
                        .filter(input -> !"generate_storyboard".equals(capability) || !"mc".equals(input.key()))
                        .limit(maxRefs)
                        .map(input -> new ProviderInput(input.key(), input.bucket(), input.objectKey()))
                        .toList();
            }
            if (resolved.isEmpty()) {
                throw missingImage("referenceImages", null);
            }
            return resolved;
        }
        if (references.isArray() && !references.isEmpty() && references.size() <= maxRefs) {
            List<ProviderInput> resolved = new ArrayList<>(references.size());
            for (JsonNode entry : references) {
                if (!entry.isTextual() || entry.textValue().isBlank()) {
                    throw new StepFailedException("contract_violation",
                            "referenceImages entries must name run inputs");
                }
                String key = entry.textValue();
                resolved.add(available.stream()
                        .filter(input -> key.equals(input.key()))
                        .findFirst()
                        .map(input -> new ProviderInput(input.key(), input.bucket(), input.objectKey()))
                        .orElseThrow(() -> missingImage(key, null)));
            }
            return List.copyOf(resolved);
        }
        throw new StepFailedException("contract_violation",
                "referenceImages must be 'all' or an array of 1 to 3 input keys");
    }

    private boolean isArrayInput(String input) {
        if (input == null || input.isBlank()) {
            return false;
        }
        try {
            return objectMapper.readTree(input).isArray();
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    private List<ProviderInput> resolveLipsyncInputs(StepContext context, Map<String, Object> rawInput) {
        String runScope = "runs/" + context.runId() + "/";
        if (isArrayInput(context.storedInput())) {
            List<MediaJobInput> entries = storedInputs(context.storedInput(), "video/audio");
            return List.of(
                    findScopedInput(entries, "video", runScope),
                    findScopedInput(entries, "audio", runScope));
        }
        if (isArrayInput(context.input())) {
            List<MediaJobInput> entries = storedInputs(context.input(), "video/audio");
            return List.of(
                    findScopedInput(entries, "video", runScope),
                    findScopedInput(entries, "audio", runScope));
        }
        return List.of(
                extractAssetInput(context.runId(), rawInput, "video"),
                extractAssetInput(context.runId(), rawInput, "audio"));
    }

    private ProviderInput findScopedInput(List<MediaJobInput> entries, String key, String runScope) {
        return entries.stream()
                .filter(entry -> key.equals(entry.key())
                        && entry.bucket() != null && !entry.bucket().isBlank()
                        && entry.objectKey() != null && MediaJob.isBelow(runScope, entry.objectKey()))
                .findFirst()
                .map(entry -> new ProviderInput(entry.key(), entry.bucket(), entry.objectKey()))
                .orElseThrow(() -> new StepFailedException("contract_violation",
                        "lipsync_video requires '" + key + "' outputInput inside the current run"));
    }

    private ProviderInput extractAssetInput(UUID runId, Map<String, Object> input, String key) {
        Object raw = input.get(key);
        if (!(raw instanceof Map<?, ?> ref)) {
            throw new StepFailedException("contract_violation",
                    "lipsync_video requires '" + key + "' asset reference with bucket and objectKey");
        }
        Object bucket = ref.get("bucket");
        Object objectKey = ref.get("objectKey");
        if (!(bucket instanceof String b) || b.isBlank() || !(objectKey instanceof String k) || k.isBlank()) {
            throw new StepFailedException("contract_violation",
                    "lipsync_video '" + key + "' reference must include non-blank bucket and objectKey");
        }
        String runScope = "runs/" + runId + "/";
        if (!MediaJob.isBelow(runScope, k)) {
            throw new StepFailedException("contract_violation",
                    "lipsync_video '" + key + "' objectKey must be inside the current run");
        }
        return new ProviderInput(key, b, k);
    }

    private List<MediaJobInput> storedInputs(String storedInput, String key) {
        if (storedInput == null || storedInput.isBlank()) {
            throw missingImage(key, null);
        }
        try {
            return objectMapper.readValue(storedInput, INPUTS);
        } catch (JsonProcessingException e) {
            throw missingImage(key, e);
        }
    }

    private static StepFailedException missingImage(String key, Throwable cause) {
        return new StepFailedException("contract_violation",
                "Product image " + key + " is missing from the run inputs", cause);
    }
}
