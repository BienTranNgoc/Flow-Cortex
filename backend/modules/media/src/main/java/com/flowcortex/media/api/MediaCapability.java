package com.flowcortex.media.api;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;

/** Capabilities the worker executes; the closed {@code capability} enum of the job schema. */
public enum MediaCapability {
    PROBE("probe"),
    EXTRACT_AUDIO("extract_audio"),
    ALIGN_AUDIO("align_audio"),
    RENDER_VIDEO("render_video"),
    SEPARATE_AUDIO("separate_audio"),
    FETCH_VIDEO("fetch_video"),
    COMPOSE_DUB("compose_dub"),
    INSPECT("inspect"),
    CONTACT_SHEET("contact_sheet"),
    DETECT_SHOTS("detect_shots"),
    STILL("still"),
    FLIP("flip"),
    REFRAME("reframe"),
    DERIVE("derive"),
    GRADE_MATCH("grade_match"),
    CONCAT_VIDEO("concat_video"),
    CAPTION_BURN("caption_burn"),
    CLEAN_OVERLAY("clean_overlay"),
    TRANSCRIBE("transcribe"),
    COMPOSE_SALES_DUB("compose_sales_dub"),
    TIMELINE_AUDIO("timeline_audio"),
    HEAR_SPEECH("hear_speech"),
    CLIP_FRAMES("clip_frames");

    private final String value;

    MediaCapability(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    /** @throws IllegalArgumentException if {@code value} names no capability */
    public static MediaCapability fromValue(String value) {
        return Arrays.stream(values())
                .filter(capability -> capability.value.equals(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown media capability: " + value));
    }
}
