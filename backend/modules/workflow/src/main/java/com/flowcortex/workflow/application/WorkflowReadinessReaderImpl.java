package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.api.WorkflowReadiness;
import com.flowcortex.workflow.api.WorkflowReadiness.Fault;
import com.flowcortex.workflow.api.WorkflowReadiness.Kind;
import com.flowcortex.workflow.api.WorkflowReadiness.Warning;
import com.flowcortex.workflow.api.WorkflowReadinessReader;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Implementation of {@link WorkflowReadinessReader}: the run-start checks, run on the live steps without a run. */
@Service
class WorkflowReadinessReaderImpl implements WorkflowReadinessReader {

    private final WorkflowWriteAccess writeAccess;
    private final WorkflowStepRepository workflowStepRepository;
    private final StepExecutorRegistry registry;
    private final WorkflowReadinessGuard guard;
    private final WorkflowDataEntryRepository dataEntries;

    WorkflowReadinessReaderImpl(WorkflowWriteAccess writeAccess, WorkflowStepRepository workflowStepRepository,
            StepExecutorRegistry registry, WorkflowReadinessGuard guard, WorkflowDataEntryRepository dataEntries) {
        this.dataEntries = dataEntries;
        this.writeAccess = writeAccess;
        this.workflowStepRepository = workflowStepRepository;
        this.registry = registry;
        this.guard = guard;
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowReadiness readinessOf(UUID callerId, UUID workflowId) {
        Workflow workflow = writeAccess.requireOwned(Caller.member(callerId), workflowId);
        List<WorkflowStep> steps = workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(workflow.getId());
        List<StepDef> defs = RunStartGuards.defsOf(steps);
        Map<Integer, LocalizedMessage> incomplete = new TreeMap<>(guard.faults(defs));
        InputFormSteps.faults(InputForm.read(workflow.getInputForm()), defs, registry::snapshotsRunInputs)
                .forEach(incomplete::putIfAbsent);
        List<Fault> faults = new ArrayList<>();
        if (steps.isEmpty()) {
            incomplete.values().forEach(message -> faults.add(new Fault(0, null, Kind.INCOMPLETE, message)));
        }
        for (WorkflowStep step : steps) {
            LocalizedMessage reason = incomplete.get((int) step.getStepOrder());
            if (reason != null) {
                faults.add(new Fault(step.getStepOrder(), step.getId(), Kind.INCOMPLETE, reason));
            }
            if (!registry.isAvailable(step.getType(), step.getConfig())) {
                faults.add(new Fault(step.getStepOrder(), step.getId(), Kind.UNAVAILABLE,
                        new LocalizedMessage("workflow.readiness.unavailable", step.getType())));
            }
        }
        return new WorkflowReadiness(faults.isEmpty(), List.copyOf(faults), dataStoreWarnings(workflow.getId(), steps),
                registry.unavailableTypes());
    }

    private List<Warning> dataStoreWarnings(UUID workflowId, List<WorkflowStep> steps) {
        if (steps.stream().allMatch(step -> DataStoreReferences.keyOf(step.getInputRef()).isEmpty())) {
            return List.of();
        }
        Map<Integer, String> unknown = DataStoreReferences.unknownKeys(WorkflowCarry.of(steps),
                dataEntries.findKeys(workflowId));
        return steps.stream().filter(step -> unknown.containsKey((int) step.getStepOrder()))
                .map(step -> new Warning(step.getStepOrder(), step.getId(), new LocalizedMessage(
                        "workflow.readiness.dataKeyUnknown", unknown.get((int) step.getStepOrder()))))
                .toList();
    }
}
