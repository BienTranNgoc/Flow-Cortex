package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.api.CvCheckCapabilities;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
class CvCheckCapabilitiesAdapter implements CvCheckCapabilities {

    private final CvCheckService cvCheckService;
    private final CvJobRecommendationService jobRecommendationService;
    private final CvCheckProperties properties;

    CvCheckCapabilitiesAdapter(
            CvCheckService cvCheckService,
            CvJobRecommendationService jobRecommendationService,
            CvCheckProperties properties) {
        this.cvCheckService = cvCheckService;
        this.jobRecommendationService = jobRecommendationService;
        this.properties = properties;
    }

    @Override
    public boolean enabled() {
        return properties.enabled();
    }

    @Override
    public EvalOutcome evaluate(String cvText, String jobDescription, int pageCount, String lang) {
        return switch (cvCheckService.check(cvText, jobDescription, pageCount, lang)) {
            case CvCheckService.Outcome.Report ok -> new EvalOutcome.Report(ok.report().toString());
            case CvCheckService.Outcome.Refused refused ->
                new EvalOutcome.Refused(mapRefusal(refused.reason()), refused.detail());
        };
    }

    @Override
    public JobsOutcome recommendJobs(
            String primaryRole,
            String seniority,
            List<String> topSkills,
            String location,
            String lang) {
        return switch (jobRecommendationService.recommend(primaryRole, seniority, topSkills, location, lang)) {
            case CvJobRecommendationService.Outcome.Found ok -> new JobsOutcome.Found(ok.payload().toString());
            case CvJobRecommendationService.Outcome.Refused refused ->
                new JobsOutcome.Refused(mapRefusal(refused.reason()));
        };
    }

    private static RefusalKind mapRefusal(CvCheckService.Refusal refusal) {
        return switch (refusal) {
            case NOT_A_CV -> RefusalKind.NOT_A_CV;
            case INVALID_JD -> RefusalKind.INVALID_JD;
            case BLOCKED -> RefusalKind.BLOCKED;
            case BUSY -> RefusalKind.BUSY;
            case UNAVAILABLE -> RefusalKind.UNAVAILABLE;
        };
    }
}
