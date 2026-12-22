package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.api.CvCheckCapabilities;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.JobsOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.RefusalKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecommendJobsStepExecutorTest {

    @Test
    void extractsJobProfileFromUpstreamEvaluateCvOutput() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        when(caps.enabled()).thenReturn(true);
        when(caps.recommendJobs("Java Backend Developer", "Middle", List.of("Java", "Spring Boot"), "Vietnam", "vi"))
                .thenReturn(new JobsOutcome.Found("{\"jobs\":[{\"title\":\"Java Dev\"}]}"));

        RecommendJobsStepExecutor executor = new RecommendJobsStepExecutor(caps);
        assertThat(executor.type()).isEqualTo("recommend_jobs");
        assertThat(executor.available()).isTrue();

        String upstream = """
                {
                  "overallScore": 85,
                  "jobProfile": {
                    "primaryRole": "Java Backend Developer",
                    "seniority": "Middle",
                    "topSkills": ["Java", "Spring Boot"],
                    "location": "Vietnam"
                  }
                }
                """;
        String out = executor.execute(context("recommend_jobs", 2, upstream, null));
        assertThat(out).contains("Java Dev");
        verify(caps).recommendJobs("Java Backend Developer", "Middle", List.of("Java", "Spring Boot"), "Vietnam", "vi");
    }

    @Test
    void jsonWithoutAPrimaryRoleFailsTheStepInsteadOfBecomingTheQuery() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        RecommendJobsStepExecutor executor = new RecommendJobsStepExecutor(caps);

        assertThatThrownBy(() -> executor.execute(context("recommend_jobs", 2, "{\"overallScore\": 85}", null)))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("primaryRole")
                .extracting(e -> ((StepFailedException) e).code())
                .isEqualTo("input_rejected");
        verifyNoInteractions(caps);
    }

    @Test
    void mapsBusyRefusalToProviderQuotaExceeded() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        when(caps.recommendJobs("QA Engineer", null, List.of(), null, "vi"))
                .thenReturn(new JobsOutcome.Refused(RefusalKind.BUSY));

        RecommendJobsStepExecutor executor = new RecommendJobsStepExecutor(caps);
        assertThatThrownBy(() -> executor.execute(context("recommend_jobs", 2, "QA Engineer", null)))
                .isInstanceOf(StepFailedException.class)
                .extracting(e -> ((StepFailedException) e).code())
                .isEqualTo("provider_quota_exceeded");
    }
}
