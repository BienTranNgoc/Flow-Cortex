package com.flowcortex.workflow.application.advideo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.media.api.MediaAssetInput;
import com.flowcortex.media.api.MediaJobInput;
import com.flowcortex.media.api.MediaOutput;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.application.HumanSteps;
import com.flowcortex.workflow.domain.RunStep;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AdVideoStepConfigSupport {

    static final String TEMPLATE_SHOWROOM = "showroom-v1";
    static final String TEMPLATE_MC = "mc-v1";
    static final String STEP_GENERATE_SPEECH = "generate_speech";
    static final String STEP_GENERATE_STORYBOARD = "generate_storyboard";
    static final String STEP_GENERATE_KEYFRAME = "generate_keyframe";
    static final String STEP_GENERATE_VIDEO = "generate_video";
    static final String STEP_LIPSYNC_VIDEO = "lipsync_video";
    static final String STEP_RENDER_VIDEO = "render_video";
    static final String STEP_CONCAT_VIDEO = "concat_video";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<MediaOutput>> OUTPUTS_TYPE = new TypeReference<>() { };

    private AdVideoStepConfigSupport() {
    }

    static String normalizeOptional(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static MediaAssetInput rekeyAsset(MediaAssetInput asset, String key) {
        MediaJobInput input = asset.input();
        return new MediaAssetInput(asset.assetId(), new MediaJobInput(key, input.bucket(), input.objectKey()));
    }

    static String productAssetJson(List<MediaJobInput> allInputs) {
        return json(allInputs.stream()
                .filter(input -> input.key() != null && input.key().startsWith("image_"))
                .toList());
    }

    static String productJson(AdVideoDraft draft) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("productName", draft.productName());
        payload.put("description", draft.description());
        if (draft.cta() != null) {
            payload.put("cta", draft.cta());
        }
        if (draft.price() != null) {
            payload.put("price", draft.price());
        }
        if (draft.promotion() != null) {
            payload.put("promotion", draft.promotion());
        }
        if (draft.templateId() != null && !TEMPLATE_SHOWROOM.equals(draft.templateId())) {
            payload.put("templateId", draft.templateId());
        }
        if (draft.backgroundPresetId() != null) {
            payload.put("scenePreset", draft.backgroundPresetId());
        }
        if (draft.sceneNote() != null) {
            payload.put("sceneNote", draft.sceneNote());
        }
        if (draft.sceneTexts() != null) {
            payload.put("sceneTexts", draft.sceneTexts());
            // No script step makes the revision a clip job must name.
            payload.put("sourceRevisionId", UUID.randomUUID().toString());
        }
        return json(payload);
    }

    static String enrichStepConfig(String stepType, String rawConfig, AdVideoDraft draft) {
        if (HumanSteps.APPROVAL_CHECKPOINT.equals(stepType) && draft.autoApprove()
                && !isKeyframeReviewConfig(rawConfig)) {
            try {
                Map<String, Object> config = rawConfig == null || rawConfig.isBlank()
                        ? new LinkedHashMap<>()
                        : JSON.readValue(rawConfig, MAP_TYPE);
                config.put("autoApprove", true);
                return JSON.writeValueAsString(config);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Ad Video step config is not valid JSON", e);
            }
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        if (STEP_GENERATE_SPEECH.equals(stepType)) {
            if (draft.voiceGender() != null) {
                defaults.put("voiceGender", draft.voiceGender());
            }
            if (draft.templateId() != null && !TEMPLATE_SHOWROOM.equals(draft.templateId())) {
                defaults.put("templateId", draft.templateId());
            } else if ("music_only".equals(draft.audioMode())) {
                defaults.put("audioMode", "music_only");
            }
        } else if (STEP_GENERATE_STORYBOARD.equals(stepType)) {
            if (draft.templateId() != null && !TEMPLATE_SHOWROOM.equals(draft.templateId())) {
                defaults.put("templateId", draft.templateId());
            }
            if (draft.backgroundPresetId() != null) {
                defaults.put("scenePreset", draft.backgroundPresetId());
            }
            if (draft.sceneNote() != null) {
                defaults.put("sceneNote", draft.sceneNote());
            }
        } else if (STEP_GENERATE_KEYFRAME.equals(stepType)) {
            if (draft.backgroundPresetId() != null) {
                defaults.put("scenePreset", draft.backgroundPresetId());
            }
            if (draft.sceneNote() != null) {
                defaults.put("sceneNote", draft.sceneNote());
            }
        }
        if (defaults.isEmpty()) {
            return rawConfig;
        }
        try {
            Map<String, Object> config = rawConfig == null || rawConfig.isBlank()
                    ? new LinkedHashMap<>()
                    : JSON.readValue(rawConfig, MAP_TYPE);
            config.put("payloadDefaults", defaults);
            return JSON.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ad Video step config is not valid JSON", e);
        }
    }

    static String mergeKeyframePayloadDefaults(String rawConfig, String backgroundPresetId, String sceneNote) {
        if (backgroundPresetId == null && sceneNote == null) {
            return rawConfig;
        }
        Map<String, Object> additions = new LinkedHashMap<>();
        if (backgroundPresetId != null) {
            additions.put("scenePreset", backgroundPresetId);
        }
        if (sceneNote != null) {
            additions.put("sceneNote", sceneNote);
        }
        return mergePayloadDefaults(rawConfig, additions);
    }

    static String mergePayloadDefaults(String rawConfig, Map<String, Object> additions) {
        if (additions.isEmpty()) {
            return rawConfig;
        }
        try {
            Map<String, Object> config = rawConfig == null || rawConfig.isBlank()
                    ? new LinkedHashMap<>()
                    : JSON.readValue(rawConfig, MAP_TYPE);
            Map<String, Object> defaults = new LinkedHashMap<>();
            Object existing = config.get("payloadDefaults");
            if (existing instanceof Map<?, ?> map) {
                map.forEach((k, v) -> defaults.put(String.valueOf(k), v));
            }
            defaults.putAll(additions);
            config.put("payloadDefaults", defaults);
            return JSON.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ad Video step config is not valid JSON", e);
        }
    }

    static String withPromptSuffix(String rawConfig, String suffix) {
        try {
            Map<String, Object> config = rawConfig == null || rawConfig.isBlank()
                    ? new LinkedHashMap<>()
                    : JSON.readValue(rawConfig, MAP_TYPE);
            config.put("promptSuffix", suffix);
            return JSON.writeValueAsString(config);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ad Video step config is not valid JSON", e);
        }
    }

    static boolean isKeyframeReviewConfig(String config) {
        if (config == null || config.isBlank()) {
            return false;
        }
        try {
            JsonNode kind = JSON.readTree(config).get("kind");
            return kind != null && "keyframe_review".equals(kind.asText());
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    static boolean namesReferenceImage(String config) {
        if (config == null || config.isBlank()) {
            return false;
        }
        try {
            JsonNode tree = JSON.readTree(config);
            return tree.has("referenceImage") || tree.has("referenceImages");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ad Video step config is not valid JSON", e);
        }
    }

    static List<MediaOutput> parseStoredOutputs(RunStep step) {
        if (step.getOutputs() == null || step.getOutputs().isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(step.getOutputs(), OUTPUTS_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored outputs of step " + step.getId() + " are not readable", e);
        }
    }

    static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Ad Video input could not be serialized", e);
        }
    }
}
