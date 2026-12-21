package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.api.WorkflowStepView;
import java.util.List;
import org.springframework.stereotype.Component;

/** Implementation of {@link WorkflowCostEstimator} over {@link StepPricer}. */
@Component
class WorkflowCostEstimatorImpl implements WorkflowCostEstimator {

    private final CreditAccounts creditAccounts;
    private final StepPricer pricer;

    WorkflowCostEstimatorImpl(CreditAccounts creditAccounts, StepPricer pricer) {
        this.creditAccounts = creditAccounts;
        this.pricer = pricer;
    }

    @Override
    public Long estimatedCredits(List<WorkflowStepView> steps) {
        if (!creditAccounts.enabled()) {
            return null;
        }
        return EstimateBreakdown.of(steps.stream()
                .map(step -> new EstimateBreakdown.Item(step.id(), step.stepOrder(), step.type(), step.config()))
                .toList(), pricer, pricer::typePrices).totalCredits();
    }
}
