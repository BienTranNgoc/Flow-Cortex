package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.api.CvCheckCapabilities.EvalOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.JobsOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.RefusalKind;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class CvCheckCapabilitiesAdapterTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final CvCheckService cvCheckService = mock(CvCheckService.class);
    private final CvJobRecommendationService jobService = mock(CvJobRecommendationService.class);

    private CvCheckCapabilitiesAdapter adapter(boolean enabled) {
        return new CvCheckCapabilitiesAdapter(
                cvCheckService,
                jobService,
                new CvCheckProperties(enabled, 10, 20, 20, 30, false));
    }

    @Test
    void enabledDelegatesToProperties() {
        assertThat(adapter(true).enabled()).isTrue();
        assertThat(adapter(false).enabled()).isFalse();
    }

    @Test
    void evaluateMapsReportToJsonString() {
        ObjectNode report = mapper.createObjectNode().put("overallScore", 84);
        when(cvCheckService.check("cv", "jd", 2, "vi"))
                .thenReturn(new CvCheckService.Outcome.Report(report));

        EvalOutcome outcome = adapter(true).evaluate("cv", "jd", 2, "vi");

        assertThat(outcome).isInstanceOfSatisfying(EvalOutcome.Report.class,
                r -> assertThat(r.json()).contains("\"overallScore\":84"));
    }

    @ParameterizedTest
    @CsvSource({
        "NOT_A_CV, NOT_A_CV",
        "INVALID_JD, INVALID_JD",
        "BLOCKED, BLOCKED",
        "BUSY, BUSY",
        "UNAVAILABLE, UNAVAILABLE"
    })
    void evaluateMapsEveryRefusalKind(CvCheckService.Refusal source, RefusalKind expected) {
        when(cvCheckService.check("cv", "jd", 1, "en"))
                .thenReturn(new CvCheckService.Outcome.Refused(source, "reason-detail"));

        EvalOutcome outcome = adapter(true).evaluate("cv", "jd", 1, "en");

        assertThat(outcome).isEqualTo(new EvalOutcome.Refused(expected, "reason-detail"));
    }

    @Test
    void recommendJobsMapsFoundAndRefusedOutcomes() {
        ObjectNode payload = mapper.createObjectNode().put("primaryRole", "Java Backend");
        when(jobService.recommend("Java Backend", "Middle", List.of("Java"), "Hanoi", "vi"))
                .thenReturn(new CvJobRecommendationService.Outcome.Found(payload));

        JobsOutcome found = adapter(true).recommendJobs("Java Backend", "Middle", List.of("Java"), "Hanoi", "vi");
        assertThat(found).isInstanceOfSatisfying(JobsOutcome.Found.class,
                f -> assertThat(f.json()).contains("Java Backend"));

        when(jobService.recommend("Java Backend", "Middle", List.of("Java"), "Hanoi", "en"))
                .thenReturn(new CvJobRecommendationService.Outcome.Refused(CvCheckService.Refusal.BUSY));

        JobsOutcome refused = adapter(true).recommendJobs("Java Backend", "Middle", List.of("Java"), "Hanoi", "en");
        assertThat(refused).isEqualTo(new JobsOutcome.Refused(RefusalKind.BUSY));
    }
}
