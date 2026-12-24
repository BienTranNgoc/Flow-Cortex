package com.flowcortex.workflow.application.advideo;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoDraft;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import io.swagger.v3.oas.annotations.media.Schema;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Built-in Ad Video templates, MC portraits and 9:16 background presets served from classpath. */
@Component
public class AdVideoPresetCatalog {

    /** Ids are stable; the member app translates each template's name and summary from its id. */
    public record TemplateSpec(
            String id,
            int version,
            @Schema(nullable = true) Long estimatedCredits,
            int maxProductImages,
            List<String> requiredRoles,
            List<String> optionalRoles,
            boolean available) {
    }

    public record McPreset(
            String id,
            String voiceGender,
            String imageUrl,
            String resourcePath) {
    }

    public record BackgroundPreset(
            String id,
            String imageUrl,
            String resourcePath) {
    }

    private final boolean mcEnabled;
    private final boolean filmEnabled;
    private final WorkflowStepRepository workflowSteps;

    public AdVideoPresetCatalog() {
        this(false, null);
    }

    public AdVideoPresetCatalog(boolean mcEnabled, WorkflowStepRepository workflowSteps) {
        this(workflowSteps, mcEnabled, false);
    }

    @Autowired
    public AdVideoPresetCatalog(
            WorkflowStepRepository workflowSteps,
            @Value("${flowcortex.ad-video.mc-enabled:false}") boolean mcEnabled,
            @Value("${flowcortex.ad-video.film-enabled:false}") boolean filmEnabled) {
        this.mcEnabled = mcEnabled;
        this.filmEnabled = filmEnabled;
        this.workflowSteps = workflowSteps;
    }

    private static final List<String> SHOWROOM_DEFAULT_STEPS = List.of(
            "generate_script", "generate_storyboard", "generate_speech",
            "generate_video", "render_video");

    private static final List<String> MC_DEFAULT_STEPS = List.of(
            "generate_script", "generate_storyboard", "generate_speech",
            "generate_keyframe", "generate_video", "generate_video", "lipsync_video", "render_video");

    private static List<TemplateSpec> buildTemplates(boolean mcAvailable, boolean filmAvailable,
            Long showroomCredits, Long mcCredits, Long filmCredits) {
        return List.of(
                new TemplateSpec(
                        "showroom-v1",
                        1,
                        showroomCredits,
                        3,
                        List.of("product"),
                        List.of("background"),
                        true),
                new TemplateSpec(
                        "mc-v1",
                        1,
                        mcCredits,
                        3,
                        List.of("product", "mc"),
                        List.of("background"),
                        mcAvailable),
                new TemplateSpec(
                        AdVideoDraft.FILM_TEMPLATE,
                        1,
                        filmCredits,
                        3,
                        List.of("product"),
                        List.of(),
                        filmAvailable));
    }

    private static final List<McPreset> MC_PRESETS = List.of(
            new McPreset("mc-nu-tre", "female",
                    "/api/v1/ad-videos/presets/mc/mc-nu-tre",
                    "ad-video-presets/mc/mc-nu-tre.jpg"),
            new McPreset("mc-nu-thanh-lich", "female",
                    "/api/v1/ad-videos/presets/mc/mc-nu-thanh-lich",
                    "ad-video-presets/mc/mc-nu-thanh-lich.jpg"),
            new McPreset("mc-nam-nang-dong", "male",
                    "/api/v1/ad-videos/presets/mc/mc-nam-nang-dong",
                    "ad-video-presets/mc/mc-nam-nang-dong.jpg"));

    private static final List<BackgroundPreset> BACKGROUND_PRESETS = List.of(
            new BackgroundPreset("bg-studio-minimal",
                    "/api/v1/ad-videos/presets/backgrounds/bg-studio-minimal",
                    "ad-video-presets/backgrounds/bg-studio-minimal.jpg"),
            new BackgroundPreset("bg-warm-wood",
                    "/api/v1/ad-videos/presets/backgrounds/bg-warm-wood",
                    "ad-video-presets/backgrounds/bg-warm-wood.jpg"),
            new BackgroundPreset("bg-luxury-dark",
                    "/api/v1/ad-videos/presets/backgrounds/bg-luxury-dark",
                    "ad-video-presets/backgrounds/bg-luxury-dark.jpg"),
            new BackgroundPreset("bg-cafe-modern",
                    "/api/v1/ad-videos/presets/backgrounds/bg-cafe-modern",
                    "ad-video-presets/backgrounds/bg-cafe-modern.jpg"));

    private static final Map<String, McPreset> MC_BY_ID = MC_PRESETS.stream()
            .collect(Collectors.toUnmodifiableMap(McPreset::id, Function.identity()));

    private static final Map<String, BackgroundPreset> BG_BY_ID = BACKGROUND_PRESETS.stream()
            .collect(Collectors.toUnmodifiableMap(BackgroundPreset::id, Function.identity()));

    public List<TemplateSpec> templates() {
        return templates(null);
    }

    public List<TemplateSpec> templates(CreditAccounts credits) {
        List<WorkflowStep> showroomDefinitions = workflowSteps != null
                ? workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.ID)
                : List.of();
        List<WorkflowStep> mcDefinitions = workflowSteps != null
                ? workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)
                : List.of();
        boolean mcAvailable = mcEnabled && AdVideoService.hasMcSteps(mcDefinitions);
        boolean filmAvailable = filmEnabled && workflowSteps != null && AdVideoService.hasFilmSteps(
                workflowSteps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.FILM_ID));
        Long showroomCredits = null;
        Long mcCredits = null;
        Long filmCredits = null;
        if (credits != null && credits.enabled()) {
            List<String> showroomSteps = showroomDefinitions.isEmpty()
                    ? SHOWROOM_DEFAULT_STEPS
                    : showroomDefinitions.stream().map(WorkflowStep::getType).toList();
            List<String> mcSteps = mcDefinitions.isEmpty()
                    ? MC_DEFAULT_STEPS
                    : mcDefinitions.stream().map(WorkflowStep::getType).toList();
            showroomCredits = credits.estimate(showroomSteps);
            mcCredits = credits.estimate(mcSteps);
            filmCredits = credits.estimate(AdVideoService.FILM_STEPS);
        }
        return buildTemplates(mcAvailable, filmAvailable, showroomCredits, mcCredits, filmCredits);
    }

    public List<McPreset> mcPresets() {
        return MC_PRESETS;
    }

    public List<BackgroundPreset> backgroundPresets() {
        return BACKGROUND_PRESETS;
    }

    public boolean isValidMcPreset(String id) {
        return id != null && MC_BY_ID.containsKey(id);
    }

    public boolean isValidBackgroundPreset(String id) {
        return id != null && BG_BY_ID.containsKey(id);
    }

    public byte[] loadPresetImage(String category, String id) {
        String resourcePath = switch (category) {
            case "mc" -> MC_BY_ID.containsKey(id) ? MC_BY_ID.get(id).resourcePath() : null;
            case "backgrounds" -> BG_BY_ID.containsKey(id) ? BG_BY_ID.get(id).resourcePath() : null;
            default -> null;
        };
        if (resourcePath == null) {
            throw new NotFoundException(new LocalizedMessage("workflow.adVideo.presetNotFound"));
        }
        ClassPathResource resource = new ClassPathResource(resourcePath);
        if (!resource.exists()) {
            throw new NotFoundException(new LocalizedMessage("workflow.adVideo.presetNotFound"));
        }
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read preset image " + resourcePath, e);
        }
    }
}
