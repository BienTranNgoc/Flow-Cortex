package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.cvcheck.api.CvCheckCapabilities;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.JobsOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.RefusalKind;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class RecommendJobsStepExecutor implements StepExecutor {

    static final String TYPE = "recommend_jobs";
    private static final Duration MAX_RUNTIME = Duration.ofMinutes(2);

    private final CvCheckCapabilities cvCheck;
    private final ObjectMapper json = new ObjectMapper();

    RecommendJobsStepExecutor(CvCheckCapabilities cvCheck) {
        this.cvCheck = cvCheck;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Pool pool() {
        return Pool.PROVIDER;
    }

    @Override
    public Duration maxRuntime() {
        return MAX_RUNTIME;
    }

    @Override
    public boolean available() {
        return cvCheck.enabled();
    }

    @Override
    public String execute(StepContext context) {
        String raw = context.input() == null ? "" : context.input().strip();
        if (raw.isEmpty()) {
            throw new StepFailedException("input_rejected", "A target job role or CV evaluation output is required.");
        }
        String primaryRole = raw;
        String seniority = null;
        List<String> topSkills = List.of();
        String location = null;
        String lang = "vi";

        if (raw.startsWith("{")) {
            JsonNode root = null;
            try {
                root = json.readTree(raw);
            } catch (Exception ignored) {
                // Not JSON: treat raw input as a role string.
            }
            if (root != null) {
                JsonNode profile = root.has("jobProfile") && root.path("jobProfile").isObject()
                        ? root.path("jobProfile")
                        : root;
                if (!profile.isObject() || !profile.has("primaryRole")) {
                    throw new StepFailedException("input_rejected", "The input JSON has no primaryRole.");
                }
                primaryRole = profile.path("primaryRole").asText("").strip();
                seniority = blankToNull(profile.path("seniority").asText(""));
                location = blankToNull(profile.path("location").asText(""));
                topSkills = readSkills(profile.path("topSkills"));
                String requestedLang = root.path("lang").asText("").strip();
                if (!requestedLang.isEmpty()) {
                    lang = requestedLang;
                }
            }
        }

        if (primaryRole.isEmpty()) {
            throw new StepFailedException("input_rejected", "Primary role is required for job recommendations.");
        }

        return switch (cvCheck.recommendJobs(primaryRole, seniority, topSkills, location, lang)) {
            case JobsOutcome.Found found -> found.json();
            case JobsOutcome.Refused refused -> throw mapRefusal(refused.kind());
        };
    }

    private static List<String> readSkills(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : node) {
            String value = item.asText("").strip();
            if (!value.isEmpty()) {
                out.add(value);
            }
        }
        return out;
    }

    private static String blankToNull(String value) {
        String trimmed = value == null ? "" : value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static StepFailedException mapRefusal(RefusalKind kind) {
        return switch (kind) {
            case BUSY -> new StepFailedException("provider_quota_exceeded", "Job recommendation service is busy.");
            case BLOCKED, NOT_A_CV, INVALID_JD ->
                new StepFailedException("input_rejected", "Job recommendation request was rejected.");
            case UNAVAILABLE ->
                new StepFailedException("provider_unavailable", "Job recommendation service is unavailable.");
        };
    }
}
