package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.RunStepCredits;
import com.flowcortex.workflow.api.RunStepView;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link RunStepCredits}: the charges come from one grouped ledger read, the estimates from one
 * read of the run's step rows priced by {@link StepPricer} the way the workflow estimate prices a step.
 */
@Component
class RunStepCreditsImpl implements RunStepCredits {

    private final CreditAccounts creditAccounts;
    private final RunStepRepository runSteps;
    private final StepPricer pricer;

    RunStepCreditsImpl(CreditAccounts creditAccounts, RunStepRepository runSteps, StepPricer pricer) {
        this.creditAccounts = creditAccounts;
        this.runSteps = runSteps;
        this.pricer = pricer;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, StepCredits> forRun(RunView run) {
        if (!creditAccounts.enabled()) {
            return Map.of();
        }
        Map<UUID, Long> ledger = creditAccounts.chargedForRunSteps(run.id());
        List<RunStep> rows = runSteps.findByRunId(run.id());
        // An item of any attempt of an iterate step maps to that step, so a retry never drops the earlier charges.
        Map<UUID, UUID> parentOf = new HashMap<>();
        for (RunStep row : rows) {
            if (row.getParentStepId() != null) {
                parentOf.put(row.getId(), row.getParentStepId());
            }
        }
        Map<UUID, Long> chargedByStep = new HashMap<>();
        ledger.forEach((id, credits) -> chargedByStep.merge(parentOf.getOrDefault(id, id), credits, Long::sum));
        Map<UUID, Long> estimates = estimates(rows);
        Map<UUID, StepCredits> byStep = new HashMap<>();
        for (RunStepView step : run.steps()) {
            byStep.put(step.id(), new StepCredits(chargedByStep.getOrDefault(step.id(), 0L), estimates.get(step.id())));
        }
        return byStep;
    }

    /** The priced top-level steps' credits by run step id; a step that cannot be priced is absent. */
    private Map<UUID, Long> estimates(List<RunStep> rows) {
        List<EstimateBreakdown.Item> items = rows.stream()
                .filter(step -> step.getParentStepId() == null)
                .sorted(Comparator.comparingInt(RunStep::getStepOrder))
                .map(step -> new EstimateBreakdown.Item(step.getId(), step.getStepOrder(), step.getType(),
                        step.getConfig()))
                .toList();
        Map<UUID, Long> byStep = new HashMap<>();
        for (WorkflowEstimateView.Line line : EstimateBreakdown.of(items, pricer, pricer::typePrices).steps()) {
            if (line.credits() != null) {
                byStep.put(line.stepId(), line.credits());
            }
        }
        return byStep;
    }
}
