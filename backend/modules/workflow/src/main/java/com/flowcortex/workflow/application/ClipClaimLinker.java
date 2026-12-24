package com.flowcortex.workflow.application;

import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Clock;
import java.time.Instant;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Attaches the place a start took of the daily clip allowance to the run it became. Runs inside the transaction that
 * saved the run, so the claim and the run commit together. Only a run created just now may take a claim, so an event
 * for an older run (a regenerate that reuses it) never takes another start's place.
 */
@Component
class ClipClaimLinker {

    private final ClipGuardProperties properties;
    private final WorkflowRunRepository runs;
    private final RunStepRepository steps;
    private final ClipRunClaims claims;
    private final Clock clock;

    ClipClaimLinker(ClipGuardProperties properties, WorkflowRunRepository runs, RunStepRepository steps,
            ClipRunClaims claims, Clock clock) {
        this.properties = properties;
        this.runs = runs;
        this.steps = steps;
        this.claims = claims;
        this.clock = clock;
    }

    @EventListener
    void link(WorkflowRunStartedEvent event) {
        if (!properties.active() || !properties.limitOn()) {
            return;
        }
        WorkflowRun run = runs.findById(event.runId()).orElse(null);
        Instant now = clock.instant();
        // A film run takes no place, so it must not take the one another start of the member just claimed.
        if (run == null || FilmWorkflow.ID.equals(run.getWorkflowId())
                || run.getStartedAt().isBefore(now.minus(ClipRunClaims.UNLINKED_HOLD))) {
            return;
        }
        boolean hasClip = steps.findByRunIdOrderByStepOrderAsc(run.getId()).stream()
                .anyMatch(step -> ClipSteps.TYPES.contains(step.getType()));
        if (hasClip) {
            runs.flush();
            claims.link(run.getId(), run.getOwnerId(), now);
        }
    }
}
