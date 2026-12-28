package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.RateQuantity;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreditRunStartGuardTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final RateLine IMAGE_LINE = new RateLine(
            "image.gen", PricingUnit.PER_IMAGE, "fal", "flux-dev", null,
            new RateQuantity(null, 2L, null, null, null, null, null, null, null));

    private static final class PrePricedExecutor implements StepExecutor {

        @Override
        public String type() {
            return "image.gen";
        }

        @Override
        public Mode mode() {
            return Mode.INLINE;
        }

        @Override
        public Duration maxRuntime() {
            return FailStepExecutor.INLINE_MAX_RUNTIME;
        }

        @Override
        public List<RateLine> rateLines(String config) {
            return List.of(IMAGE_LINE);
        }

        @Override
        public String execute(StepContext context) {
            return "";
        }
    }

    private final CreditAccounts credits = mock(CreditAccounts.class);
    private final ModelCatalog catalog = mock(ModelCatalog.class);
    private final StepExecutorRegistry registry = new StepExecutorRegistry(
            List.of(new EchoStepExecutor(), new PrePricedExecutor()));
    private final CreditRunStartGuard guard = new CreditRunStartGuard(
            credits, registry, catalog, LlmTextProperties.DEFAULTS);

    @Test
    void doesNothingWhenCreditsDisabled() {
        when(credits.enabled()).thenReturn(false);

        guard.check(OWNER, WORKFLOW, List.of(new StepDef(1, "llm", "llm.text", "{}", null)),
                new StartContext(false));

        verify(credits).requirePriced(any());
        verify(credits).enabled();
        verifyNoMoreInteractions(credits, catalog);
    }

    @Test
    void aRunOfAFilmThatCostsNothingStartsWithoutCreditsAndNoOtherRunDoes() {
        when(credits.enabled()).thenReturn(true);
        List<StepDef> steps = List.of(new StepDef(1, "echo", "echo", "{}", null));
        StartContext context = new StartContext(false);

        for (long balance : new long[] {0L, -5L}) {
            when(credits.balance(OWNER)).thenReturn(balance);
            assertThatCode(() -> guard.check(OWNER, FilmWorkflow.ID, steps, context)).doesNotThrowAnyException();
            assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, steps, context))
                    .isInstanceOf(InsufficientCreditsException.class);
        }

        when(credits.estimate(List.of("echo"))).thenReturn(1L);
        assertThatThrownBy(() -> guard.check(OWNER, FilmWorkflow.ID, steps, context))
                .isInstanceOf(InsufficientCreditsException.class);
    }

    @Test
    void estimatesResolvedLlmTextModelAndRefusesLowBalanceUnlessAcknowledged() {
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(OWNER)).thenReturn(100L);
        ModelResolveRequest expectedReq = new ModelResolveRequest(
                "llm.text", "gemini-2.5-pro", null, "gemini-3.8-flash", true);
        when(catalog.resolve(expectedReq)).thenReturn(
                new ModelResolution.Resolved("llm.text", "gemini-2.5-pro", "gemini", "text"));
        List<RateLine> expectedLines = TextCall.lines(new TextModel("gemini", "gemini-2.5-pro"), 1000L, 500L);
        when(credits.estimateLines(expectedLines)).thenReturn(250L);

        List<StepDef> steps = List.of(new StepDef(1, "ask", "llm.text", "{\"model\":\"gemini-2.5-pro\"}", null));

        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(false)))
                .isInstanceOfSatisfying(InsufficientCreditsException.class, e -> {
                    assertThat(e.balance()).isEqualTo(100L);
                    assertThat(e.required()).isEqualTo(250L);
                });

        assertThatCode(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(true)))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesZeroBalanceEvenWhenAcknowledged() {
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(OWNER)).thenReturn(0L);
        when(catalog.resolve(any(ModelResolveRequest.class))).thenReturn(
                new ModelResolution.Resolved("llm.text", "gemini-2.5-flash", "gemini", "text"));
        when(credits.estimateLines(any())).thenReturn(10L);

        List<StepDef> steps = List.of(new StepDef(1, "ask", "llm.text", "{}", null));

        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(true)))
                .isInstanceOf(InsufficientCreditsException.class);
    }

    @Test
    void refusesUnpricedLlmTextModelFailFast() {
        when(credits.enabled()).thenReturn(true);
        when(catalog.resolve(any(ModelResolveRequest.class))).thenReturn(
                new ModelResolution.Resolved("llm.text", "gemini-experimental", "gemini", "text"));
        when(credits.estimateLines(any())).thenThrow(new IllegalStateException("no rate card"));

        List<StepDef> steps = List.of(
                new StepDef(2, "ask", "llm.text", "{\"model\":\"gemini-experimental\"}", null));

        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(false)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(CreditRunStartGuard.CODE_MODEL_UNPRICED);
                    assertThat(e.getErrors()).containsOnlyKeys("step2");
                    assertThat(e.getErrors().get("step2").code()).isEqualTo("workflow.credit.modelUnpriced");
                    assertThat(e.getErrors().get("step2").args()).containsExactly(2, "gemini-experimental");
                });
    }

    @Test
    void sumsLlmTextIterateChildPrePricedRateLinesAndStandardSteps() {
        when(credits.enabled()).thenReturn(true);
        when(credits.balance(OWNER)).thenReturn(1000L);
        when(catalog.resolve(new ModelResolveRequest("llm.text", null, "fast", "gemini-3.8-flash", true)))
                .thenReturn(new ModelResolution.Resolved("llm.text", "gemini-2.5-flash-lite", "gemini", "text"));
        List<RateLine> llmLines = TextCall.lines(new TextModel("gemini", "gemini-2.5-flash-lite"), 1000L, 500L);
        when(credits.estimateLines(llmLines)).thenReturn(30L);
        when(credits.estimateLines(List.of(IMAGE_LINE))).thenReturn(80L);
        when(credits.estimate(List.of("echo", "iterate"))).thenReturn(5L);

        List<StepDef> steps = List.of(
                new StepDef(1, "echo", "echo", null, null),
                new StepDef(2, "draw", "image.gen", "{}", null),
                new StepDef(3, "loop", "iterate",
                        "{\"child\":{\"type\":\"llm.text\",\"config\":{\"tier\":\"fast\"}},\"maxItems\":4}", null));

        // 5 (echo + iterate) + 80 (image.gen) + 4 * 30 (iterate llm.text) = 205
        when(credits.balance(OWNER)).thenReturn(204L);
        assertThatThrownBy(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(false)))
                .isInstanceOfSatisfying(InsufficientCreditsException.class, e ->
                        assertThat(e.required()).isEqualTo(205L));

        when(credits.balance(OWNER)).thenReturn(205L);
        assertThatCode(() -> guard.check(OWNER, WORKFLOW, steps, new StartContext(false)))
                .doesNotThrowAnyException();
    }
}
