package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.IterateStepConfig;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The one price of a workflow step by its pins: the run start credit check and every estimate shown to a
 * member read it, so the number a member sees is the number a run start requires. An {@code llm.text} step is
 * priced by the model its {@code model}/{@code tier} pin (or the default) resolves to, at the configured estimate
 * token counts; a type that declares rate lines for its config ({@code image.gen} with a pinned model) by those
 * lines; an {@code iterate} step as its child priced {@code maxItems} times. Whatever a rate line does not price
 * is handed back as {@link Priced#leftoverTypes()}, to be priced at the type's per-run price by the caller.
 */
@Component
class StepPricer {

    private final CreditAccounts creditAccounts;
    private final StepExecutorRegistry registry;
    private final ModelCatalog modelCatalog;
    private final LlmTextProperties llmTextProperties;

    StepPricer(CreditAccounts creditAccounts, StepExecutorRegistry registry, ModelCatalog modelCatalog,
            LlmTextProperties llmTextProperties) {
        this.creditAccounts = creditAccounts;
        this.registry = registry;
        this.modelCatalog = modelCatalog;
        this.llmTextProperties = llmTextProperties;
    }

    /**
     * What one step costs by its pins. {@code credits} is the part rate lines price; {@code leftoverTypes} are the
     * step types left to their per-run price (an iterate step lists itself and one child per item that no line
     * priced). When {@code modelUnpriced} or {@code failure} is set the step cannot be priced and the other fields
     * are not a price: {@code modelUnpriced} names the resolved {@code llm.text} model that has no rate, and
     * {@code failure} is the pricing error of any other rate line.
     */
    record Priced(long credits, List<String> leftoverTypes, LocalizedMessage modelUnpriced,
            IllegalStateException failure) {

        static Priced of(long credits, List<String> leftoverTypes) {
            return new Priced(credits, leftoverTypes, null, null);
        }

        boolean isPriced() {
            return modelUnpriced == null && failure == null;
        }
    }

    /** Prices the step; an iterate step with a readable config is priced as its child {@code maxItems} times. */
    Priced price(int stepOrder, String type, String config) {
        if (IterateStepConfig.TYPE.equals(type) && IterateStepConfig.fault(config) == null) {
            IterateStepConfig iterate = IterateStepConfig.parse(config);
            Priced child = priceOne(stepOrder, iterate.childType(), iterate.childConfig(), iterate.maxItems());
            List<String> leftover = new ArrayList<>(List.of(IterateStepConfig.TYPE));
            leftover.addAll(child.leftoverTypes());
            return new Priced(child.credits(), leftover, child.modelUnpriced(), child.failure());
        }
        return priceOne(stepOrder, type, config, 1);
    }

    /**
     * The per-run price of each distinct type that has one, for the types {@link Priced#leftoverTypes()} left over.
     * A type with no price (no mapping, an {@code mc} mapping or no active row) is left out of the answer, so its
     * step reads as unpriced instead of failing the whole read.
     */
    Map<String, Long> typePrices(Collection<String> types) {
        try {
            return creditAccounts.stepPrices(types);
        } catch (IllegalStateException e) {
            Map<String, Long> prices = new LinkedHashMap<>();
            for (String type : types) {
                try {
                    prices.putAll(creditAccounts.stepPrices(List.of(type)));
                } catch (IllegalStateException unpriced) {
                    // no price for this type: its steps stay out of the sum and are reported as unpriced
                    continue;
                }
            }
            return prices;
        }
    }

    private Priced priceOne(int stepOrder, String type, String config, int multiplier) {
        if (LlmTextStepExecutor.TYPE.equals(type) && modelCatalog != null) {
            LlmTextConfig.Pins pins = LlmTextConfig.readPins(config);
            ModelResolution resolution = modelCatalog.resolve(new ModelResolveRequest(
                    type, pins.model(), pins.tier(), llmTextProperties.defaultModel(), true));
            if (resolution instanceof ModelResolution.Resolved resolved) {
                List<RateLine> lines = TextCall.lines(new TextModel(resolved.providerKey(), resolved.modelKey()),
                        llmTextProperties.estimateInputTokens(), llmTextProperties.estimateOutputTokens());
                try {
                    return Priced.of(Math.multiplyExact(creditAccounts.estimateLines(lines), multiplier), List.of());
                } catch (IllegalStateException e) {
                    return new Priced(0L, List.of(),
                            new LocalizedMessage("workflow.credit.modelUnpriced", stepOrder, resolved.modelKey()),
                            null);
                }
            }
        }
        List<RateLine> lines = registry.find(type).map(executor -> executor.rateLines(config)).orElse(List.of());
        if (!lines.isEmpty()) {
            try {
                return Priced.of(Math.multiplyExact(creditAccounts.estimateLines(lines), multiplier), List.of());
            } catch (IllegalStateException e) {
                return new Priced(0L, List.of(), null, e);
            }
        }
        return Priced.of(0L, Collections.nCopies(multiplier, type));
    }
}
