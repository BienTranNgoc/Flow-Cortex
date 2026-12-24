package com.flowcortex.workflow.web.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.ClipAvailability;
import com.flowcortex.workflow.api.ClipAvailabilityReader;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.application.advideo.AdVideoPresetCatalog;
import com.flowcortex.workflow.application.advideo.AdVideoService;
import com.flowcortex.workflow.web.CurrentUserResolver;
import com.flowcortex.workflow.web.RunResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class AdVideosControllerTest {

    private final AdVideoService adVideos = mock(AdVideoService.class);
    private final AdVideoPresetCatalog catalog = mock(AdVideoPresetCatalog.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final ClipAvailabilityReader clipAvailability = mock(ClipAvailabilityReader.class);
    private final RunStepCredits stepCredits = mock(RunStepCredits.class);
    private final AdVideosController controller = new AdVideosController(
            adVideos, catalog, users, credits, clipAvailability, stepCredits, false);
    private final Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();

    private static RunView run(UUID runId, UUID ownerId) {
        return new RunView(runId, UUID.randomUUID(), ownerId, "running", "{}", null,
                Instant.parse("2026-12-01T10:00:00Z"), null, List.of());
    }

    @Test
    void listTemplatesAndGetPresetImageReturnCatalogData() {
        when(catalog.templates(credits)).thenReturn(List.of());
        when(catalog.mcPresets()).thenReturn(List.of());
        when(catalog.backgroundPresets()).thenReturn(List.of());

        when(clipAvailability.forOwner(null)).thenReturn(mock(ClipAvailability.class));

        ResponseEntity<AdVideosController.TemplatesResponse> templates = controller.listTemplates(null);
        assertThat(templates.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(templates.getBody().templates()).isEmpty();
        assertThat(templates.getBody().mcPresets()).isEmpty();
        assertThat(templates.getBody().backgroundPresets()).isEmpty();

        byte[] img = new byte[] {1, 2, 3};
        when(catalog.loadPresetImage("mc", "mc-1")).thenReturn(img);
        ResponseEntity<byte[]> presetResp = controller.getPresetImage("mc", "mc-1");
        assertThat(presetResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(presetResp.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_JPEG);
        assertThat(presetResp.getBody()).isEqualTo(img);
    }

    @Test
    void regenerateKeyframeReopenAndRedoDelegateToService() {
        UUID ownerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        when(users.require(jwt)).thenReturn(ownerId);
        RunView view = run(runId, ownerId);

        when(adVideos.regenerateKeyframe(runId, ownerId, null, null, false)).thenReturn(view);
        ResponseEntity<RunResponse> regenNull = controller.regenerateKeyframe(jwt, runId, null);
        assertThat(regenNull.getBody().id()).isEqualTo(runId);

        when(adVideos.regenerateKeyframe(runId, ownerId, "bg-1", "bright", true)).thenReturn(view);
        ResponseEntity<RunResponse> regenBody = controller.regenerateKeyframe(jwt, runId,
                new RegenerateKeyframeRequest("bg-1", "bright", true));
        assertThat(regenBody.getBody().id()).isEqualTo(runId);

        when(adVideos.regenerateKeyframe(runId, ownerId, "bg-2", null, false)).thenReturn(view);
        controller.regenerateKeyframe(jwt, runId, new RegenerateKeyframeRequest("bg-2", null, false));

        when(adVideos.reopenScriptReview(runId, ownerId)).thenReturn(view);
        ResponseEntity<RunResponse> reopened = controller.reopenAdVideoScript(jwt, runId);
        assertThat(reopened.getBody().id()).isEqualTo(runId);

        RedoAdVideoRequest redoReq = new RedoAdVideoRequest(List.of(2, 3), "warmer", true);
        when(adVideos.redoSteps(runId, ownerId, List.of(2, 3), "warmer", true)).thenReturn(view);
        ResponseEntity<RunResponse> redone = controller.redoAdVideoSteps(jwt, runId, redoReq);
        assertThat(redone.getBody().id()).isEqualTo(runId);
        verify(adVideos).redoSteps(eq(runId), eq(ownerId), eq(List.of(2, 3)), eq("warmer"), eq(true));
    }

    @Test
    void adVideoRunRequestConstructorsAndValidationPredicates() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        UUID mcUpload = UUID.randomUUID();
        UUID bgUpload = UUID.randomUUID();
        AdVideoRunRequest.VideoConfig video = new AdVideoRunRequest.VideoConfig("9:16");

        AdVideoRunRequest shortReq = new AdVideoRunRequest("Mug", "Desc", "Buy", "$10", "50%",
                List.of(u1), video, true);
        assertThat(shortReq.hasDistinctUploads()).isTrue();
        assertThat(shortReq.hasNoBlankOptionalClaims()).isTrue();
        assertThat(shortReq.hasSingleMcSource()).isTrue();
        assertThat(shortReq.hasSingleBackgroundSource()).isTrue();
        assertThat(shortReq.hasDistinctExtraUploads()).isTrue();
        assertThat(shortReq.hasSupportedAudioModeForTemplate()).isTrue();
        assertThat(shortReq.draft().productName()).isEqualTo("Mug");

        AdVideoRunRequest midReq = new AdVideoRunRequest("Mug", "Desc", null, null, null,
                List.of(u1, u2), video, false, "showroom-v1", "female", "   ", mcUpload, "   ", bgUpload,
                "note", "music_only");
        assertThat(midReq.hasSingleMcSource()).isTrue();
        assertThat(midReq.hasSingleBackgroundSource()).isTrue();
        assertThat(midReq.hasDistinctExtraUploads()).isTrue();
        assertThat(midReq.hasSupportedAudioModeForTemplate()).isTrue();

        AdVideoRunRequest nullUploads = new AdVideoRunRequest("Mug", "Desc", null, null, null,
                null, video, null, "mc-v1", "male", "mc-1", null, "bg-1", null, null, "voice_bgm", true);
        assertThat(nullUploads.hasDistinctUploads()).isTrue();
        assertThat(nullUploads.hasDistinctExtraUploads()).isTrue();
        assertThat(nullUploads.hasSingleMcSource()).isTrue();
        assertThat(nullUploads.hasSingleBackgroundSource()).isTrue();
        assertThat(nullUploads.hasSupportedAudioModeForTemplate()).isTrue();

        AdVideoRunRequest dupUploads = new AdVideoRunRequest("Mug", "Desc", " ", " ", " ",
                List.of(u1, u1), video, null, "mc-v1", null, "mc-1", mcUpload, "bg-1", bgUpload, null, "music_only", false);
        assertThat(dupUploads.hasDistinctUploads()).isFalse();
        assertThat(dupUploads.hasNoBlankOptionalClaims()).isFalse();
        assertThat(dupUploads.hasSingleMcSource()).isFalse();
        assertThat(dupUploads.hasSingleBackgroundSource()).isFalse();
        assertThat(dupUploads.hasSupportedAudioModeForTemplate()).isFalse();

        assertThat(new AdVideoRunRequest("Mug", "Desc", "ok", "   ", "ok", List.of(u1), video, null)
                .hasNoBlankOptionalClaims()).isFalse();
        assertThat(new AdVideoRunRequest("Mug", "Desc", "ok", "ok", "   ", List.of(u1), video, null)
                .hasNoBlankOptionalClaims()).isFalse();
        assertThat(new AdVideoRunRequest("Mug", "Desc", "   ", "ok", "ok", List.of(u1), video, null)
                .hasNoBlankOptionalClaims()).isFalse();

        AdVideoRunRequest sameExtra = new AdVideoRunRequest("Mug", "Desc", null, null, null,
                List.of(u1), video, null, null, null, null, mcUpload, null, mcUpload, null, null, null);
        assertThat(sameExtra.hasDistinctExtraUploads()).isFalse();

        AdVideoRunRequest mcInUploads = new AdVideoRunRequest("Mug", "Desc", null, null, null,
                List.of(u1), video, null, null, null, null, u1, null, null, null, null, null);
        assertThat(mcInUploads.hasDistinctExtraUploads()).isFalse();

        AdVideoRunRequest bgInUploads = new AdVideoRunRequest("Mug", "Desc", null, null, null,
                List.of(u1), video, null, null, null, null, null, null, u1, null, null, null);
        assertThat(bgInUploads.hasDistinctExtraUploads()).isFalse();

        when(adVideos.start(any(), any(), any(), any(), any(), eq(true), eq(null))).thenReturn(run(UUID.randomUUID(), UUID.randomUUID()));
        when(users.require(jwt)).thenReturn(UUID.randomUUID());
        assertThat(controller.startAdVideoRun(jwt, null, shortReq).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
