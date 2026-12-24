package com.flowcortex.workflow.web.advideo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.flowcortex.workflow.api.AdVideoDraft;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record AdVideoRunRequest(
        @NotBlank @Size(max = 200) String productName,
        @NotBlank @Size(max = 4000) String description,
        @Size(max = 500) String cta,
        @Size(max = 200) String price,
        @Size(max = 500) String promotion,
        @NotNull @Size(min = 1, max = 3) List<@NotNull UUID> uploadIds,
        @NotNull @Valid VideoConfig video,
        Boolean acknowledgeCost,
        @Pattern(regexp = "showroom-v1|mc-v1|film-v1") String templateId,
        @Pattern(regexp = "male|female") String voiceGender,
        @Size(max = 64) String mcPresetId,
        UUID mcUploadId,
        @Size(max = 64) String backgroundPresetId,
        UUID backgroundUploadId,
        @Size(max = 500) String sceneNote,
        @Pattern(regexp = "voice_bgm|music_only") String audioMode,
        Boolean autoApprove,
        @Size(min = 3, max = 3) List<@NotNull @Size(min = 10, max = 500) String> sceneTexts) {

    public AdVideoRunRequest {
        sceneTexts = AdVideoDraft.trimmed(sceneTexts);
    }

    public AdVideoRunRequest(String productName, String description, String cta, String price, String promotion,
            List<UUID> uploadIds, VideoConfig video, Boolean acknowledgeCost, String templateId, String voiceGender,
            String mcPresetId, UUID mcUploadId, String backgroundPresetId, UUID backgroundUploadId,
            String sceneNote, String audioMode, Boolean autoApprove) {
        this(productName, description, cta, price, promotion, uploadIds, video, acknowledgeCost,
                templateId, voiceGender, mcPresetId, mcUploadId, backgroundPresetId, backgroundUploadId,
                sceneNote, audioMode, autoApprove, null);
    }

    public AdVideoRunRequest(String productName, String description, String cta, String price, String promotion,
            List<UUID> uploadIds, VideoConfig video, Boolean acknowledgeCost) {
        this(productName, description, cta, price, promotion, uploadIds, video, acknowledgeCost,
                null, null, null, null, null, null, null, null, null);
    }

    public AdVideoRunRequest(String productName, String description, String cta, String price, String promotion,
            List<UUID> uploadIds, VideoConfig video, Boolean acknowledgeCost, String templateId, String voiceGender,
            String mcPresetId, UUID mcUploadId, String backgroundPresetId, UUID backgroundUploadId,
            String sceneNote, String audioMode) {
        this(productName, description, cta, price, promotion, uploadIds, video, acknowledgeCost,
                templateId, voiceGender, mcPresetId, mcUploadId, backgroundPresetId, backgroundUploadId,
                sceneNote, audioMode, null);
    }

    public record VideoConfig(@NotNull @Pattern(regexp = "9:16|16:9") String aspectRatio) {
    }

    @AssertTrue(message = "uploadIds must not contain duplicates")
    @JsonIgnore
    boolean hasDistinctUploads() {
        return uploadIds == null || uploadIds.stream().distinct().count() == uploadIds.size();
    }

    @AssertTrue(message = "price, promotion, and cta must be omitted or contain text")
    @JsonIgnore
    boolean hasNoBlankOptionalClaims() {
        return notBlankWhenPresent(price) && notBlankWhenPresent(promotion) && notBlankWhenPresent(cta);
    }

    @AssertTrue(message = "mcPresetId and mcUploadId cannot both be set")
    @JsonIgnore
    boolean hasSingleMcSource() {
        return mcPresetId == null || mcPresetId.isBlank() || mcUploadId == null;
    }

    @AssertTrue(message = "backgroundPresetId and backgroundUploadId cannot both be set")
    @JsonIgnore
    boolean hasSingleBackgroundSource() {
        return backgroundPresetId == null || backgroundPresetId.isBlank() || backgroundUploadId == null;
    }

    @AssertTrue(message = "mcUploadId and backgroundUploadId must be distinct from product uploadIds")
    @JsonIgnore
    boolean hasDistinctExtraUploads() {
        if (mcUploadId != null && mcUploadId.equals(backgroundUploadId)) {
            return false;
        }
        if (uploadIds == null) {
            return true;
        }
        return (mcUploadId == null || !uploadIds.contains(mcUploadId))
                && (backgroundUploadId == null || !uploadIds.contains(backgroundUploadId));
    }

    @AssertTrue(message = "audioMode music_only is only supported for showroom-v1")
    @JsonIgnore
    boolean hasSupportedAudioModeForTemplate() {
        return !"music_only".equals(audioMode) || !"mc-v1".equals(templateId);
    }

    @AssertTrue(message = "film-v1 takes aspectRatio 16:9 and the other templates take 9:16")
    @JsonIgnore
    boolean hasAspectRatioOfTemplate() {
        return video == null || video.aspectRatio() == null
                || isFilm() == "16:9".equals(video.aspectRatio());
    }

    @AssertTrue(message = "film-v1 needs three sceneTexts and the other templates take none")
    @JsonIgnore
    boolean hasSceneTextsOfTemplate() {
        return isFilm() == (sceneTexts != null);
    }

    @AssertTrue(message = "film-v1 takes no voice, MC, background, sceneNote or audioMode")
    @JsonIgnore
    boolean hasOnlyFilmOptions() {
        return !isFilm() || voiceGender == null && mcPresetId == null && mcUploadId == null
                && backgroundPresetId == null && backgroundUploadId == null && sceneNote == null && audioMode == null;
    }

    AdVideoDraft draft() {
        return AdVideoDraft.of(productName, description, cta, price, promotion, video.aspectRatio(),
                templateId, voiceGender, mcPresetId, backgroundPresetId, sceneNote, audioMode,
                Boolean.TRUE.equals(autoApprove), sceneTexts);
    }

    private boolean isFilm() {
        return AdVideoDraft.FILM_TEMPLATE.equals(templateId);
    }

    private static boolean notBlankWhenPresent(String value) {
        return value == null || !value.isBlank();
    }
}
