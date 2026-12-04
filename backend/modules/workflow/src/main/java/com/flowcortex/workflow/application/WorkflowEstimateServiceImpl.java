package com.flowcortex.workflow.application;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.WorkflowEstimateView;
import com.flowcortex.workflow.api.WorkflowEstimates;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implementation of {@link WorkflowEstimates}. The steps are the caller's served ones with their stored
 * configuration, since a non-owner's workflow read hides the {@code maxItems} an iterate step is charged by.
 */
@Service
class WorkflowEstimateServiceImpl implements WorkflowEstimates {

    private final WorkflowRepository workflowRepository;
    private final ServedDefinitions servedDefinitions;
    private final CreditAccounts creditAccounts;

    WorkflowEstimateServiceImpl(WorkflowRepository workflowRepository, ServedDefinitions servedDefinitions,
            CreditAccounts creditAccounts) {
        this.workflowRepository = workflowRepository;
        this.servedDefinitions = servedDefinitions;
        this.creditAccounts = creditAccounts;
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowEstimateView estimateOf(UUID callerId, UUID workflowId) {
        Workflow workflow = workflowRepository.findVisibleTo(workflowId, callerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", workflowId)));
        List<WorkflowStep> steps = servedDefinitions.stepsFor(workflow, callerId);
        return EstimateBreakdown.of(steps, creditAccounts.stepPrices(EstimateBreakdown.typesOf(steps)));
    }
}
