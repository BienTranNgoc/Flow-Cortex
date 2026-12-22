package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Copies a workflow another member shared into the caller's own drafts. The copy carries the steps and the input form
 * the caller is served (their pin, else the published version) under the name the caller sees; it takes no lock on the source, so
 * it holds what was served at read time while the source's count moves by one atomic update. The source's template rows
 * of the data store are copied as they are then (the store keeps no versions), and a source whose {@code workflow.call} step names a
 * workflow the caller cannot read is refused, since the copy would fail at that step.
 */
@Service
public class WorkflowForkService {

    private final WorkflowRepository workflowRepository;
    private final WorkflowStepRepository workflowStepRepository;
    private final ServedDefinitions servedDefinitions;
    private final StepExecutorRegistry registry;
    private final WorkflowDataEntryRepository dataEntryRepository;
    private final WorkflowDataStore dataStore;

    WorkflowForkService(WorkflowRepository workflowRepository, WorkflowStepRepository workflowStepRepository,
            ServedDefinitions servedDefinitions, StepExecutorRegistry registry,
            WorkflowDataEntryRepository dataEntryRepository, WorkflowDataStore dataStore) {
        this.workflowRepository = workflowRepository;
        this.workflowStepRepository = workflowStepRepository;
        this.servedDefinitions = servedDefinitions;
        this.registry = registry;
        this.dataEntryRepository = dataEntryRepository;
        this.dataStore = dataStore;
    }

    /**
     * @throws NotFoundException the workflow is not visible to the caller
     * @throws UnprocessableEntityException the caller owns the workflow ({@code CANNOT_FORK_OWN})
     * @throws UnprocessableEntityException also {@code FORK_REFERENCE_UNRESOLVED}: a call step names a workflow the
     *         caller cannot read
     * @throws ConflictException the workflow is the fixed Ad Video workflow
     * @throws LocalizedStatusException 403: the owner has not allowed forking
     * @throws UnprocessableEntityException the served steps hold a step that reads a member connector
     *         ({@code CANNOT_FORK_CONNECTOR_STEP})
     */
    @Transactional
    public WorkflowView fork(UUID callerId, UUID sourceId) {
        Workflow source = workflowRepository.findVisibleTo(sourceId, callerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("workflow.notFound", sourceId)));
        List<StepDefinition> served = WorkflowCarry.of(servedDefinitions.stepsFor(source, callerId));
        boolean holdsConnectorCall = served.stream()
                .anyMatch(step -> ConnectorStepOwnerGuard.readsMemberConnector(step.type()));
        ForkEligibility.refusal(source.getId(), source.getOwnerId(), source.isAllowFork(), holdsConnectorCall,
                callerId).ifPresent(WorkflowForkService::refuse);
        refuseUnresolvedCalls(served, callerId);

        Workflow copy = Workflow.forkOf(UUID.randomUUID(), callerId, source.getName(), source.getId());
        copy.setInputForm(InputForm.write(servedDefinitions.inputFieldsFor(source, callerId)));
        Workflow fork = workflowRepository.save(copy);
        List<WorkflowStep> steps = workflowStepRepository.saveAll(WorkflowCarry.copySteps(served, fork.getId()));
        dataStore.seed(fork.getId(), WorkflowCarry.seedsOf(WorkflowCarry.sharedWithRunners(
                dataEntryRepository.findByWorkflowIdOrderByUpdatedAtDesc(source.getId()))));
        workflowRepository.incrementForkCount(source.getId());

        return WorkflowMapper.toWorkflowView(fork, steps, registry::isRemote, registry::isAvailable,
                registry::snapshotsRunInputs);
    }

    /** A {@code workflow.call} step would fail at run time if the new owner cannot read the workflow it names. */
    private void refuseUnresolvedCalls(List<StepDefinition> served, UUID callerId) {
        List<Integer> unresolved = WorkflowCallReferences.unresolved(served, callerId, workflowRepository);
        if (unresolved.isEmpty()) {
            return;
        }
        Map<String, LocalizedMessage> errors = new LinkedHashMap<>();
        unresolved.forEach(order -> errors.put("step" + order + ".config",
                new LocalizedMessage("workflow.artifact.issue.reference_unresolved", order)));
        throw new UnprocessableEntityException(new LocalizedMessage("workflow.fork.referenceUnresolved"),
                "FORK_REFERENCE_UNRESOLVED", errors);
    }

    private static void refuse(ForkEligibility.Refusal refusal) {
        throw switch (refusal) {
            case OWN -> new UnprocessableEntityException(new LocalizedMessage("workflow.fork.own"),
                    "CANNOT_FORK_OWN");
            case FIXED -> new ConflictException(new LocalizedMessage("workflow.copy.fixedWorkflow"));
            case NOT_ALLOWED -> new LocalizedStatusException(HttpStatus.FORBIDDEN,
                    new LocalizedMessage("workflow.fork.notAllowed"));
            case CONNECTOR_STEP -> new UnprocessableEntityException(
                    new LocalizedMessage("workflow.fork.connectorStep"), "CANNOT_FORK_CONNECTOR_STEP");
        };
    }
}
