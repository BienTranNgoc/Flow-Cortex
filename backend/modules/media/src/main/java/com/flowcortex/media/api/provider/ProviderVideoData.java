package com.flowcortex.media.api.provider;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Contract returned by {@code generate_video} and {@code lipsync_video}. */
public record ProviderVideoData(
        @NotBlank @Pattern(regexp = "vertical_ad_clip_v1|vertical_ad_clip_v2|vertical_ad_lipsync_v1") String profile,
        @NotNull Integer durationSeconds,
        @NotBlank @Pattern(regexp = "seedance|veo|wan|minimax|h3|kling_lipsync|fixture") String provider,
        @NotBlank @Size(max = 200) String model,
        @NotBlank @Pattern(regexp = "9:16|16:9") String aspectRatio,
        @NotBlank @Pattern(regexp = "480p|720p|768p") String resolution,
        @NotNull UUID sourceRevisionId,
        @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String idempotencyKey,
        @NotBlank @Size(max = 200) String providerTaskId,
        @NotBlank @Pattern(regexp = "mp4") String format,
        // Present only when the job carried a vendor ledger block.
        @JsonInclude(JsonInclude.Include.NON_NULL) @Pattern(regexp = "[0-9a-f]{64}") String fingerprint,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Pattern(regexp = "[0-9a-f]{64}") String requestKey) {

    public ProviderVideoData(String profile, Integer durationSeconds, String provider, String model,
            String aspectRatio, String resolution, UUID sourceRevisionId, String idempotencyKey,
            String providerTaskId, String format) {
        this(profile, durationSeconds, provider, model, aspectRatio, resolution, sourceRevisionId, idempotencyKey,
                providerTaskId, format, null, null);
    }

    @AssertTrue(message = "durationSeconds must be between 2 and 10")
    @JsonIgnore
    public boolean isValidDuration() {
        return durationSeconds != null && durationSeconds >= 2 && durationSeconds <= 10;
    }
}
