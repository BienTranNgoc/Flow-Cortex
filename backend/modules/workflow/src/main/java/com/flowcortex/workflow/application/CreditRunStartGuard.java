package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.credit.api.RateLine;
import com.flowcortex.credit.api.TextCall;
import com.flowcortex.credit.api.TextModel;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.llm.api.ModelResolution;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.api.RunStartGuard;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Refuses a start the member cannot pay for: a balance of zero or less always, a balance below the
 * estimate unless the member acknowledged the cost. Startup fails when a step type the engine can
 * run has no rate-card price, whatever the credits switch says.
 */
@Component
@Order(2)
class CreditRunStartGuard implements RunStartGuard {

    static final String CODE_MODEL_UNPRICED = "MODEL_UNPRICED";

    private final CreditAccounts creditAccounts;
    private final StepExecutorRegistry registry;
    private final ModelCatalog modelCatalog;
    private final LlmTextProperties llmTextProperties;

    CreditRunStartGuard(CreditAccounts creditAccounts, StepExecutorRegistry registry) {
        this(creditAccounts, registry, null, LlmTextProperties.DEFAULTS);
    }

    @Autowired
    CreditRunStartGuard(CreditAccounts creditAccounts, StepExecutorRegistry registry,
            ModelCatalog modelCatalog, LlmTextProperties llmTextProperties) {
        Set<String> runnable = new TreeSet<>(registry.knownTypes());
        runnable.addAll(HumanSteps.TYPES);
        creditAccounts.requirePriced(runnable);
        this.creditAccounts = creditAccounts;
        this.registry = registry;
        this.modelCatalog = modelCatalog;
        this.llmTextProperties = llmTextProperties;
    }

    @Override
    public void check(UUID ownerId, UUID workflowId, List<StepDef> steps, StartContext context) {
        if (!creditAccounts.enabled()) {
            return;
        }
        long totalRequired = 0L;
        List<String> remainingTypes = new ArrayList<>();
        Map<String, LocalizedMessage> unpriced = new LinkedHashMap<>();
        for (StepDef step : steps) {
            if (IterateStepConfig.TYPE.equals(step.type()) && IterateStepConfig.fault(step.config()) == null) {
                IterateStepConfig iterate = IterateStepConfig.parse(step.config());
                remainingTypes.add(IterateStepConfig.TYPE);
                totalRequired = Math.addExact(totalRequired, priceStep(step.order(), iterate.childType(),
                        iterate.childConfig(), iterate.maxItems(), remainingTypes, unpriced));
            } else {
                totalRequired = Math.addExact(totalRequired, priceStep(step.order(), step.type(),
                        step.config(), 1, remainingTypes, unpriced));
            }
        }
        if (!unpriced.isEmpty()) {
            throw new UnprocessableEntityException(unpriced.values().iterator().next(), CODE_MODEL_UNPRICED, unpriced);
        }
        if (!remainingTypes.isEmpty()) {
            totalRequired = Math.addExact(totalRequired, creditAccounts.estimate(remainingTypes));
        }
        long balance = creditAccounts.balance(ownerId);
        if (balance <= 0 || (balance < totalRequired && !context.acknowledgeCost())) {
            throw new InsufficientCreditsException(balance, totalRequired);
        }
    }

    private long priceStep(int stepOrder, String type, String config, int multiplier,
            List<String> remainingTypes, Map<String, LocalizedMessage> unpriced) {
        if (LlmTextStepExecutor.TYPE.equals(type) && modelCatalog != null) {
            LlmTextConfig.Pins pins = LlmTextConfig.readPins(config);
            ModelResolution resolution = modelCatalog.resolve(new ModelResolveRequest(
                    type, pins.model(), pins.tier(), llmTextProperties.defaultModel(), true));
            if (resolution instanceof ModelResolution.Resolved resolved) {
                List<RateLine> lines = TextCall.lines(new TextModel(resolved.providerKey(), resolved.modelKey()),
                        llmTextProperties.estimateInputTokens(), llmTextProperties.estimateOutputTokens());
                try {
                    return Math.multiplyExact(creditAccounts.estimateLines(lines), multiplier);
                } catch (IllegalStateException e) {
                    unpriced.putIfAbsent("step" + stepOrder,
                            new LocalizedMessage("workflow.credit.modelUnpriced", stepOrder, resolved.modelKey()));
                    return 0L;
                }
            }
        }
        List<RateLine> lines = registry.find(type).map(executor -> executor.rateLines(config)).orElse(List.of());
        if (!lines.isEmpty()) {
            return Math.multiplyExact(creditAccounts.estimateLines(lines), multiplier);
        }
        remainingTypes.addAll(Collections.nCopies(multiplier, type));
        return 0L;
    }
}
