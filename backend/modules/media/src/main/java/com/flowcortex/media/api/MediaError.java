package com.flowcortex.media.api;

import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.NotNull;

/** The error block of an {@code error} result. */
public record MediaError(@NotNull Code code, @NotNull String message, @NotNull Boolean retryable) {

    /** The closed {@code error.code} enum of the result schema. */
    public enum Code {
        INPUT_REJECTED("input_rejected"),
        PROBE_FAILED("probe_failed"),
        AUDIO_EXTRACTION_FAILED("audio_extraction_failed"),
        AUDIO_ALIGNMENT_FAILED("audio_alignment_failed"),
        AUDIO_ALIGNMENT_OUT_OF_RANGE("audio_alignment_out_of_range"),
        PROVIDER_CAPABILITY_UNAVAILABLE("provider_capability_unavailable"),
        PROVIDER_REQUEST_FAILED("provider_request_failed"),
        PROVIDER_RESPONSE_INVALID("provider_response_invalid"),
        PROVIDER_TIMEOUT("provider_timeout"),
        PROVIDER_NO_CAPACITY("provider_no_capacity"),
        CONTRACT_VIOLATION("contract_violation"),
        RUN_TIMEOUT("run_timeout"),
        DURATION_EXCEEDED("duration_exceeded"),
        NO_AUDIO_STREAM("no_audio_stream"),
        SPEECH_TOO_LONG("speech_too_long"),
        SIBLING_FAILED("sibling_failed"),
        RUN_CANCELLED("run_cancelled"),
        SEPARATION_FAILED("separation_failed"),
        DIARIZATION_FAILED("diarization_failed"),
        BEAT_DETECTION_FAILED("beat_detection_failed"),
        NO_BEATS_DETECTED("no_beats_detected"),
        COMPOSE_FAILED("compose_failed"),
        AUDIO_MIX_FAILED("audio_mix_failed"),
        VIDEO_CONCAT_FAILED("video_concat_failed"),
        TOO_MANY_SEGMENTS_DROPPED("too_many_segments_dropped"),
        NO_SPEECH_DETECTED("no_speech_detected"),
        VOICE_ALIGNMENT_FAILED("voice_alignment_failed");

        private final String value;

        Code(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }
    }
}
