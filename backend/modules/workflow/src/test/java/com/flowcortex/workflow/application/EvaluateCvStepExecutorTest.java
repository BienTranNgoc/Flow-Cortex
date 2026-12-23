package com.flowcortex.workflow.application;

import static com.flowcortex.workflow.application.DubFixtures.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.api.CvCheckCapabilities;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.EvalOutcome;
import com.flowcortex.cvcheck.api.CvCheckCapabilities.RefusalKind;
import org.junit.jupiter.api.Test;

class EvaluateCvStepExecutorTest {

    @Test
    void evaluatesJsonInputWithOptionalJdAndReturnsReportJson() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        when(caps.enabled()).thenReturn(true);
        when(caps.evaluate("Sample CV text", "Target JD text", 1, "en"))
                .thenReturn(new EvalOutcome.Report("{\"overallScore\":86}"));

        EvaluateCvStepExecutor executor = new EvaluateCvStepExecutor(caps);
        assertThat(executor.type()).isEqualTo("evaluate_cv");
        assertThat(executor.maxRuntime()).isGreaterThan(java.time.Duration.ofSeconds(140));
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.pool()).isEqualTo(StepExecutor.Pool.PROVIDER);
        assertThat(executor.available()).isTrue();

        String out = executor.execute(context("evaluate_cv", 1,
                "{\"cvText\":\"Sample CV text\",\"jobDescription\":\"Target JD text\",\"pageCount\":1,\"lang\":\"en\"}",
                null));

        assertThat(out).isEqualTo("{\"overallScore\":86}");
        verify(caps).evaluate("Sample CV text", "Target JD text", 1, "en");
    }

    @Test
    void acceptsPlainCvTextAndMapsRefusalsToTaxonomyCodes() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        when(caps.evaluate("Plain resume text", null, 0, "vi"))
                .thenReturn(new EvalOutcome.Refused(RefusalKind.NOT_A_CV, "Not a resume"));

        EvaluateCvStepExecutor executor = new EvaluateCvStepExecutor(caps);
        assertThatThrownBy(() -> executor.execute(context("evaluate_cv", 1, "Plain resume text", null)))
                .isInstanceOf(StepFailedException.class)
                .hasMessageContaining("Not a resume")
                .extracting(e -> ((StepFailedException) e).code())
                .isEqualTo("input_rejected");
    }

    @Test
    void rejectsBlankInputBeforeCallingCapability() {
        CvCheckCapabilities caps = mock(CvCheckCapabilities.class);
        EvaluateCvStepExecutor executor = new EvaluateCvStepExecutor(caps);
        assertThatThrownBy(() -> executor.execute(context("evaluate_cv", 1, "   ", null)))
                .isInstanceOf(StepFailedException.class)
                .extracting(e -> ((StepFailedException) e).code())
                .isEqualTo("input_rejected");
    }
}
