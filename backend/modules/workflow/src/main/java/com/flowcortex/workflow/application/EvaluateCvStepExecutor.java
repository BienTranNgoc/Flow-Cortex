package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.cvcheck.api.CvCheckCapabilities;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.EvalOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.RefusalKind;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
class EvaluateCvStepExecutor implements StepExecutor {

    static final String TYPE = "evaluate_cv";
    /** Above the 140 s the CV check gives one evaluation, so a step is not closed while its report is written. */
    private static final Duration MAX_RUNTIME = Duration.ofMinutes(3);

    private final CvCheckCapabilities cvCheck;
    private final ObjectMapper json = new ObjectMapper();

    EvaluateCvStepExecutor(CvCheckCapabilities cvCheck) {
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
            throw new StepFailedException("input_rejected", "CV text is required.");
        }
        String cvText = raw;
        String jobDescription = null;
        int pageCount = 0;
        String lang = "vi";

        if (raw.startsWith("{")) {
            try {
                JsonNode node = json.readTree(raw);
                if (node.isObject() && node.has("cvText")) {
                    cvText = node.path("cvText").asText("").strip();
                    String jd = node.path("jobDescription").asText("").strip();
                    jobDescription = jd.isEmpty() ? null : jd;
                    pageCount = node.path("pageCount").asInt(0);
                    String requestedLang = node.path("lang").asText("").strip();
                    if (!requestedLang.isEmpty()) {
                        lang = requestedLang;
                    }
                }
            } catch (Exception ignored) {
                // Fall back to treating raw input as plain CV text.
            }
        }

        if (cvText.isEmpty()) {
            throw new StepFailedException("input_rejected", "CV text is required.");
        }

        return switch (cvCheck.evaluate(cvText, jobDescription, pageCount, lang)) {
            case EvalOutcome.Report report -> report.json();
            case EvalOutcome.Refused refused -> throw mapRefusal(refused.kind(), refused.detail());
        };
    }

    private static StepFailedException mapRefusal(RefusalKind kind, String detail) {
        return switch (kind) {
            case NOT_A_CV -> new StepFailedException("input_rejected",
                    detail == null || detail.isBlank() ? "Input does not look like a CV." : detail);
            case INVALID_JD -> new StepFailedException("input_rejected",
                    detail == null || detail.isBlank() ? "Job Description is invalid or too short." : detail);
            case BLOCKED -> new StepFailedException("input_rejected", "Content was blocked by safety policy.");
            case BUSY -> new StepFailedException("provider_quota_exceeded", "CV evaluation service is busy.");
            case UNAVAILABLE -> new StepFailedException("provider_unavailable", "CV evaluation service is unavailable.");
        };
    }
}
