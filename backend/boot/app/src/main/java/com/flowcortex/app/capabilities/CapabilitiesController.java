package com.flowcortex.app.capabilities;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tells the SPA which opt-in flows are live, so the UI can hide entry points whose backend would
 * otherwise refuse the run. Lives in {@code :boot:app} (composition root) by Modulith's
 * module-boundary rules: it reads the media kill switch through the exported {@link MediaJobs}
 * port and the
 * {@code flowcortex.ad-video.enabled} flag owned by {@code :modules:workflow}.
 *
 * <p>The same data also lives on the per-endpoint failure mode
 * ({@code AdVideosController} returns 503 when the flag is off) — the endpoint is a hint, not
 * a contract; the backend remains the source of truth.
 */
@RestController
@RequestMapping("/api/v1")
public class CapabilitiesController {

    private final MediaJobs mediaJobs;
    private final boolean adVideoEnabled;

    public CapabilitiesController(
            MediaJobs mediaJobs,
            @org.springframework.beans.factory.annotation.Value(
                    "${flowcortex.ad-video.enabled:false}") boolean adVideoEnabled) {
        this.mediaJobs = mediaJobs;
        this.adVideoEnabled = adVideoEnabled;
    }

    @GetMapping(value = "/capabilities", produces = MediaType.APPLICATION_JSON_VALUE)
    public CapabilitiesResponse capabilities() {
        return new CapabilitiesResponse(mediaJobs.isEnabled(), adVideoEnabled, AdVideoWorkflow.ID);
    }

    /** {@code adVideoWorkflowId} lets the SPA tell the Ad Video workflow apart without its own copy of the id. */
    public record CapabilitiesResponse(boolean mediaEnabled, boolean adVideoEnabled, UUID adVideoWorkflowId) {
    }
}
