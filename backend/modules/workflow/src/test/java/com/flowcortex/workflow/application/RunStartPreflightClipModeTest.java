package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.RunStartGuard;
import com.flowcortex.workflow.application.ServedDefinitions.ServedSteps;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A batch's preflight only checks the clip allowance; a real run start takes its place. */
class RunStartPreflightClipModeTest {

    private static final UUID OWNER = UUID.randomUUID();

    private final List<ClipClaimMode> seen = new ArrayList<>();
    private final Workflow workflow = mock(Workflow.class);
    private final RunStartPreflight preflight;

    RunStartPreflightClipModeTest() {
        RunStartGuard probe = (ownerId, workflowId, steps, context) -> seen.add(ClipClaimMode.current());
        ServedDefinitions served = mock(ServedDefinitions.class);
        when(served.served(workflow, OWNER)).thenReturn(new ServedSteps(List.of(
                new WorkflowStep(UUID.randomUUID(), UUID.randomUUID(), (short) 1, "Echo", "echo", null)), null,
                List.of()));
        preflight = new RunStartPreflight(mock(WorkflowRepository.class), served,
                new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC()), mock(MediaJobs.class),
                new RunStartGuards(List.of(probe)), true);
    }

    @Test
    void aBatchPreflightOnlyChecks() {
        preflight.checkStepsWithoutClaim(OWNER, workflow, false);
        assertThat(seen).containsExactly(ClipClaimMode.CHECK_ONLY);
    }

    @Test
    void aRunStartClaims() {
        preflight.checkSteps(OWNER, workflow, preflight.served(OWNER, workflow), false);
        assertThat(seen).containsExactly(ClipClaimMode.CLAIM);
    }
}
