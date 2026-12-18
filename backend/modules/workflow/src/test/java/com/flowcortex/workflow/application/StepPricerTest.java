package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.PricingUnit;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.RateQuantity;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@link StepPricer}: the one price of a step by its pins, shared by the run start guard and the estimates. */
class StepPricerTest {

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
    private final StepPricer pricer = new StepPricer(credits, registry, catalog, LlmTextProperties.DEFAULTS);

    private void resolves(ModelResolveRequest request, String modelKey, long price) {
        when(catalog.resolve(request)).thenReturn(new ModelResolution.Resolved("llm.text", modelKey, "gemini", "text"));
        when(credits.estimateLines(TextCall.lines(new TextModel("gemini", modelKey), 1000L, 500L))).thenReturn(price);
    }

    @Test
    void aStepWithNoPinIsPricedAtTheDefaultModel() {
        resolves(new ModelResolveRequest("llm.text", null, null, "gemini-3.8-flash", true), "gemini-3.8-flash", 6L);

        StepPricer.Priced priced = pricer.price(1, "llm.text", "{}");

        assertThat(priced.credits()).isEqualTo(6L);
        assertThat(priced.leftoverTypes()).isEmpty();
        assertThat(priced.isPriced()).isTrue();
    }

    @Test
    void aTierPinIsPricedAtTheModelThatTierResolvesTo() {
        resolves(new ModelResolveRequest("llm.text", null, "fast", "gemini-3.8-flash", true), "gemini-lite", 3L);

        assertThat(pricer.price(1, "llm.text", "{\"tier\":\"fast\"}").credits()).isEqualTo(3L);
    }

    @Test
    void aModelPinIsPricedAtThatModel() {
        resolves(new ModelResolveRequest("llm.text", "gemini-2.5-pro", null, "gemini-3.8-flash", true),
                "gemini-2.5-pro", 250L);

        assertThat(pricer.price(1, "llm.text", "{\"model\":\"gemini-2.5-pro\"}").credits()).isEqualTo(250L);
    }

    @Test
    void anImageStepIsPricedByTheRateLinesOfItsPinnedModel() {
        when(credits.estimateLines(List.of(IMAGE_LINE))).thenReturn(80L);

        StepPricer.Priced priced = pricer.price(2, "image.gen", "{\"model\":\"flux-dev\"}");

        assertThat(priced.credits()).isEqualTo(80L);
        assertThat(priced.leftoverTypes()).isEmpty();
    }

    @Test
    void anIterateChildIsPricedByItsOwnPinTimesMaxItemsAndTheIterateTypeIsLeftOver() {
        resolves(new ModelResolveRequest("llm.text", null, "fast", "gemini-3.8-flash", true), "gemini-lite", 30L);

        StepPricer.Priced priced = pricer.price(3, "iterate",
                "{\"child\":{\"type\":\"llm.text\",\"config\":{\"tier\":\"fast\"}},\"maxItems\":4}");

        assertThat(priced.credits()).isEqualTo(120L);
        assertThat(priced.leftoverTypes()).containsExactly("iterate");
    }

    @Test
    void aTypeWithoutRateLinesIsLeftOverOncePerMultiplier() {
        StepPricer.Priced priced = pricer.price(1, "iterate", "{\"child\":{\"type\":\"echo\"},\"maxItems\":3}");

        assertThat(priced.credits()).isZero();
        assertThat(priced.leftoverTypes()).containsExactly("iterate", "echo", "echo", "echo");
    }

    @Test
    void anUnpricedResolvedModelIsReportedWithItsKeyAndStepOrder() {
        when(catalog.resolve(any(ModelResolveRequest.class))).thenReturn(
                new ModelResolution.Resolved("llm.text", "gemini-experimental", "gemini", "text"));
        when(credits.estimateLines(any())).thenThrow(new IllegalStateException("no rate card"));

        StepPricer.Priced priced = pricer.price(2, "llm.text", "{\"model\":\"gemini-experimental\"}");

        assertThat(priced.isPriced()).isFalse();
        assertThat(priced.modelUnpriced().code()).isEqualTo("workflow.credit.modelUnpriced");
        assertThat(priced.modelUnpriced().args()).containsExactly(2, "gemini-experimental");
    }

    @Test
    void aPinnedImageModelWithoutAPriceIsUnpricedAndKeepsTheCause() {
        IllegalStateException cause = new IllegalStateException("no rate card");
        when(credits.estimateLines(any())).thenThrow(cause);

        StepPricer.Priced priced = pricer.price(1, "image.gen", "{}");

        assertThat(priced.isPriced()).isFalse();
        assertThat(priced.failure()).isSameAs(cause);
    }
}
