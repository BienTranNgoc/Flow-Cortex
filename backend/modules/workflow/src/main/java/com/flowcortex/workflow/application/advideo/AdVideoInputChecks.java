package com.flowcortex.workflow.application.advideo;

import com.flowcortex.llm.api.ImageInspection;
import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.media.api.CheckedUploadImage;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.workflow.api.AdVideoDraft;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AdVideoInputChecks {
    private final MediaJobs media;
    private final ImageInspection inspection;
    private final boolean enabled;
    private final boolean workflowEnabled;
    private final boolean mcEnabled;
    private final boolean mcUploadEnabled;
    private final boolean filmEnabled;

    @Autowired
    AdVideoInputChecks(MediaJobs media, ImageInspection inspection,
            @Value("${flowcortex.ad-video.enabled:false}") boolean enabled,
            @Value("${flowcortex.workflow.enabled:true}") boolean workflowEnabled,
            @Value("${flowcortex.ad-video.mc-enabled:false}") boolean mcEnabled,
            @Value("${flowcortex.ad-video.mc-upload-enabled:false}") boolean mcUploadEnabled,
            @Value("${flowcortex.ad-video.film-enabled:false}") boolean filmEnabled) {
        this.mcUploadEnabled = mcUploadEnabled;
        this.filmEnabled = filmEnabled;
        this.media = media;
        this.inspection = inspection;
        this.enabled = enabled;
        this.workflowEnabled = workflowEnabled;
        this.mcEnabled = mcEnabled;
    }

    AdVideoInputChecks(MediaJobs media, ImageInspection inspection) {
        this(media, inspection, true, true, true, true, true);
    }

    public record Issue(String target, String code, @Schema(nullable = true) String relatedTarget) { }

    public record Result(String status, List<Issue> issues) { }

    public Result check(UUID owner, AdVideoDraft draft, List<UUID> products, UUID mc, UUID background) {
        AdVideoService.requireAvailable(enabled, workflowEnabled, media.isEnabled(), mcEnabled, filmEnabled,
                draft.templateId());
        AdVideoService.requireMcUploadAllowed(mcUploadEnabled, mc);
        Map<String, UUID> inputs = new LinkedHashMap<>();
        for (int i = 0; i < products.size(); i++) {
            inputs.put("product_" + (i + 1), products.get(i));
        }
        if (mc != null) {
            inputs.put("mc", mc);
        }
        if (background != null) {
            inputs.put("background", background);
        }
        List<Issue> issues = new ArrayList<>();
        List<LlmImage> images = new ArrayList<>();
        Map<String, String> fingerprints = new HashMap<>();
        for (var input : inputs.entrySet()) {
            String target = input.getKey();
            try {
                CheckedUploadImage image = media.inspectRunImage(owner, input.getValue());
                String first = fingerprints.putIfAbsent(image.fingerprint(), target);
                if (first == null) {
                    images.add(new LlmImage(target, image.mimeType(), image.bytes()));
                } else {
                    issues.add(new Issue(target, "duplicate_image", first));
                }
            } catch (UploadRejectedException ex) {
                issues.add(new Issue(target, issueCode(ex), null));
            }
        }
        if (!issues.isEmpty()) {
            return new Result("blocked", List.copyOf(issues));
        }
        var result = inspection.inspect(new ImageInspection.Request(ImageInspection.Profile.AD_VIDEO,
                draft.productName(), draft.description(), draft.sceneNote(), images));
        return new Result(result.status().name().toLowerCase(Locale.ROOT), result.findings().stream()
                .map(finding -> new Issue(finding.target(), finding.code().name().toLowerCase(Locale.ROOT), null))
                .toList());
    }

    private static String issueCode(UploadRejectedException refusal) {
        return switch (refusal.detail().code()) {
            case "upload.again" -> "expired_image";
            case "upload.imageTooLarge" -> "image_too_large";
            default -> "invalid_image";
        };
    }
}
