package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.RunStartGuard;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.stereotype.Component;

/** The one place that decides which start checks run and in what order. */
@Component
public class RunStartGuards {

    private final List<RunStartGuard> guards;

    @Autowired
    RunStartGuards(ObjectProvider<RunStartGuard> guards) {
        this(guards.stream().toList());
    }

    public RunStartGuards(List<RunStartGuard> guards) {
        List<RunStartGuard> ordered = new ArrayList<>(guards);
        AnnotationAwareOrderComparator.sort(ordered);
        this.guards = List.copyOf(ordered);
    }

    public void check(UUID ownerId, UUID workflowId, List<WorkflowStep> steps, StartContext context) {
        checkNewRunDefs(ownerId, workflowId, defsOf(steps), context);
    }

    /** Applies the clip region block alone, for a schedule being saved or enabled; takes no daily place. */
    void checkRegion(UUID ownerId, List<WorkflowStep> steps) {
        List<StepDef> defs = defsOf(steps);
        guards.stream()
                .filter(ClipProviderRunStartGuard.class::isInstance)
                .map(ClipProviderRunStartGuard.class::cast)
                .forEach(guard -> guard.checkRegion(ownerId, defs));
    }

    /** Runs only the readiness guards: whether the steps can start at all, with no cost or ownership check. */
    void checkReadiness(UUID ownerId, UUID workflowId, List<WorkflowStep> steps) {
        List<StepDef> defs = defsOf(steps);
        StartContext context = new StartContext(false);
        guards.stream()
                .filter(guard -> guard instanceof WorkflowReadinessGuard || guard instanceof DeliveryReadinessGuard)
                .forEach(guard -> guard.check(ownerId, workflowId, defs, context));
    }

    /**
     * Runs every guard over {@code defs}, the steps a retry re-executes inside a run that already holds its place of
     * the daily clip allowance, so that guard only checks.
     */
    void checkDefs(UUID ownerId, UUID workflowId, List<StepDef> defs, StartContext context) {
        ClipClaimMode.CHECK_ONLY.around(() -> checkNewRunDefs(ownerId, workflowId, defs, context));
    }

    /** Runs every guard over {@code defs} for a run about to be created, which takes its place of the daily allowance. */
    void checkNewRunDefs(UUID ownerId, UUID workflowId, List<StepDef> defs, StartContext context) {
        for (RunStartGuard guard : guards) {
            guard.check(ownerId, workflowId, defs, context);
        }
    }

    /**
     * Validates structural readiness against the full workflow while charging/checking per-step guards
     * only for the single step being regenerated.
     */
    public void checkSingleStep(UUID ownerId, UUID workflowId, List<WorkflowStep> allSteps, WorkflowStep targetStep,
            StartContext context) {
        ClipClaimMode.CHECK_ONLY.around(
                () -> checkSubset(ownerId, workflowId, allSteps, List.of(targetStep), context));
    }

    /**
     * Validates structural readiness against the full workflow while charging/checking per-step guards
     * only for the subset of steps being re-executed.
     */
    public void checkSubset(UUID ownerId, UUID workflowId, List<WorkflowStep> allSteps, List<WorkflowStep> targetSteps,
            StartContext context) {
        checkSubsetDefs(ownerId, workflowId, defsOf(allSteps), defsOf(targetSteps), context);
    }

    /** {@link #checkSubset} over a run's own persisted steps, which keep the shape the run was started with. */
    public void checkRunSubset(UUID ownerId, UUID workflowId, List<RunStep> allSteps, List<RunStep> targetSteps,
            StartContext context) {
        checkSubsetDefs(ownerId, workflowId, defsOfRun(allSteps), defsOfRun(targetSteps), context);
    }

    private void checkSubsetDefs(UUID ownerId, UUID workflowId, List<StepDef> allDefs, List<StepDef> subsetDefs,
            StartContext context) {
        for (RunStartGuard guard : guards) {
            guard.check(ownerId, workflowId, guard instanceof WorkflowReadinessGuard ? allDefs : subsetDefs, context);
        }
    }

    private static List<StepDef> defsOfRun(List<RunStep> steps) {
        return steps.stream()
                .map(step -> new StepDef(step.getStepOrder(), step.getType(), step.getType(), step.getConfig(),
                        step.getInputRef()))
                .toList();
    }

    static List<StepDef> defsOf(List<WorkflowStep> steps) {
        return steps.stream()
                .map(step -> new StepDef(step.getStepOrder(), step.getName(), step.getType(), step.getConfig(),
                        step.getInputRef()))
                .toList();
    }
}
