package com.flowcortex.workflow.web.advideo;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.ClipAvailability;
import com.flowcortex.workflow.api.ClipAvailabilityReader;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.application.advideo.AdVideoPresetCatalog;
import com.flowcortex.workflow.application.advideo.AdVideoService;
import com.flowcortex.workflow.web.ClipGuardProblems;
import com.flowcortex.workflow.web.CurrentUserResolver;
import com.flowcortex.workflow.web.IdempotencyKey;
import com.flowcortex.workflow.web.RunResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ad-videos")
class AdVideosController {

    private final AdVideoService adVideos;
    private final AdVideoPresetCatalog presetCatalog;
    private final CurrentUserResolver currentUserResolver;
    private final CreditAccounts creditAccounts;
    private final ClipAvailabilityReader clipAvailability;
    private final RunStepCredits stepCredits;
    private final boolean mcUploadEnabled;

    AdVideosController(AdVideoService adVideos, AdVideoPresetCatalog presetCatalog,
            CurrentUserResolver currentUserResolver, CreditAccounts creditAccounts,
            ClipAvailabilityReader clipAvailability, RunStepCredits stepCredits,
            @Value("${flowcortex.ad-video.mc-upload-enabled:false}") boolean mcUploadEnabled) {
        this.mcUploadEnabled = mcUploadEnabled;
        this.stepCredits = stepCredits;
        this.adVideos = adVideos;
        this.presetCatalog = presetCatalog;
        this.currentUserResolver = currentUserResolver;
        this.creditAccounts = creditAccounts;
        this.clipAvailability = clipAvailability;
    }

    record TemplatesResponse(
            List<AdVideoPresetCatalog.TemplateSpec> templates,
            List<AdVideoPresetCatalog.McPreset> mcPresets,
            List<AdVideoPresetCatalog.BackgroundPreset> backgroundPresets,
            ClipAvailability clipAvailability,
            boolean mcUploadEnabled) {
    }

    /** Public, so a caller without a token is judged by region alone. */
    @GetMapping(value = "/templates", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TemplatesResponse> listTemplates(@AuthenticationPrincipal Jwt jwt) {
        UUID ownerId = jwt == null ? null : currentUserResolver.require(jwt);
        return ResponseEntity.ok(new TemplatesResponse(
                presetCatalog.templates(creditAccounts),
                presetCatalog.mcPresets(),
                presetCatalog.backgroundPresets(),
                clipAvailability.forOwner(ownerId),
                mcUploadEnabled));
    }

    @GetMapping(value = "/presets/{category}/{id}", produces = MediaType.IMAGE_JPEG_VALUE)
    ResponseEntity<byte[]> getPresetImage(@PathVariable String category, @PathVariable String id) {
        byte[] bytes = presetCatalog.loadPresetImage(category, id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic().immutable())
                .contentType(MediaType.IMAGE_JPEG)
                .body(bytes);
    }

    // @ResponseStatus keeps the documented 200: a declared @ApiResponse otherwise suppresses springdoc's default one.
    @ClipGuardProblems
    @ResponseStatus(HttpStatus.OK)
    @PostMapping(value = "/runs", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> startAdVideoRun(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(value = IdempotencyKey.HEADER, required = false) String requestKey,
            @Valid @RequestBody AdVideoRunRequest request) {
        UUID ownerId = currentUserResolver.require(jwt);
        String parsedKey = IdempotencyKey.parse(requestKey);
        return ResponseEntity.ok(RunResponse.from(adVideos.start(ownerId, request.draft(), request.uploadIds(),
                request.mcUploadId(), request.backgroundUploadId(),
                Boolean.TRUE.equals(request.acknowledgeCost()), parsedKey), creditAccounts, stepCredits));
    }

    @PostMapping(value = "/runs/{runId}/keyframes/regenerate", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> regenerateKeyframe(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID runId,
            @Valid @RequestBody(required = false) RegenerateKeyframeRequest request) {
        UUID ownerId = currentUserResolver.require(jwt);
        String backgroundPresetId = request != null ? request.backgroundPresetId() : null;
        String sceneNote = request != null ? request.sceneNote() : null;
        boolean acknowledgeCost = request != null && Boolean.TRUE.equals(request.acknowledgeCost());
        return ResponseEntity.ok(RunResponse.from(adVideos.regenerateKeyframe(
                runId, ownerId, backgroundPresetId, sceneNote, acknowledgeCost), creditAccounts, stepCredits));
    }

    @PostMapping(value = "/runs/{runId}/script/reopen", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> reopenAdVideoScript(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID runId) {
        UUID ownerId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(RunResponse.from(
                adVideos.reopenScriptReview(runId, ownerId), creditAccounts, stepCredits));
    }

    @ClipGuardProblems
    @ResponseStatus(HttpStatus.OK)
    @PostMapping(value = "/runs/{runId}/redo", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<RunResponse> redoAdVideoSteps(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID runId,
            @Valid @RequestBody RedoAdVideoRequest request) {
        UUID ownerId = currentUserResolver.require(jwt);
        return ResponseEntity.ok(RunResponse.from(adVideos.redoSteps(
                runId, ownerId, request.redoSteps(), request.sceneNote(),
                Boolean.TRUE.equals(request.acknowledgeCost())), creditAccounts, stepCredits));
    }
}
