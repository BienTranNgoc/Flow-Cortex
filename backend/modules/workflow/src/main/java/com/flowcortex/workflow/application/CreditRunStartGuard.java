package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.llm.api.ModelCatalog;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.RunStartGuard;
import java.util.ArrayList;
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
 * run has no rate-card price, whatever the credits switch says. Steps are priced by {@link StepPricer},
 * the same pricing the estimates a member sees use.
 */
@Component
@Order(2)
class CreditRunStartGuard implements RunStartGuard {

    static final String CODE_MODEL_UNPRICED = "MODEL_UNPRICED";

    private final CreditAccounts creditAccounts;
    private final StepPricer pricer;

    CreditRunStartGuard(CreditAccounts creditAccounts, StepExecutorRegistry registry) {
        this(creditAccounts, registry, null, LlmTextProperties.DEFAULTS);
    }

    /** Builds its own pricer; kept for callers that wire the guard by hand. */
    CreditRunStartGuard(CreditAccounts creditAccounts, StepExecutorRegistry registry,
            ModelCatalog modelCatalog, LlmTextProperties llmTextProperties) {
        this(creditAccounts, registry, new StepPricer(creditAccounts, registry, modelCatalog, llmTextProperties));
    }

    @Autowired
    CreditRunStartGuard(CreditAccounts creditAccounts, StepExecutorRegistry registry, StepPricer pricer) {
        Set<String> runnable = new TreeSet<>(registry.knownTypes());
        runnable.addAll(HumanSteps.TYPES);
        creditAccounts.requirePriced(runnable);
        this.creditAccounts = creditAccounts;
        this.pricer = pricer;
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
            StepPricer.Priced priced = pricer.price(step.order(), step.type(), step.config());
            if (priced.failure() != null) {
                throw priced.failure();
            }
            if (priced.modelUnpriced() != null) {
                unpriced.putIfAbsent("step" + step.order(), priced.modelUnpriced());
            }
            remainingTypes.addAll(priced.leftoverTypes());
            totalRequired = Math.addExact(totalRequired, priced.credits());
        }
        if (!unpriced.isEmpty()) {
            throw new UnprocessableEntityException(unpriced.values().iterator().next(), CODE_MODEL_UNPRICED, unpriced);
        }
        if (!remainingTypes.isEmpty()) {
            totalRequired = Math.addExact(totalRequired, creditAccounts.estimate(remainingTypes));
        }
        if (totalRequired == 0 && FilmWorkflow.ID.equals(workflowId)) {
            // The server's own free work on a film, such as hearing a line that took the last credits.
            return;
        }
        long balance = creditAccounts.balance(ownerId);
        if (balance <= 0 || (balance < totalRequired && !context.acknowledgeCost())) {
            throw new InsufficientCreditsException(balance, totalRequired);
        }
    }
}
