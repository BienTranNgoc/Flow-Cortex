package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.RunStartGuard;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowStep;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.Order;

/** Which entry points take a place of the daily clip allowance: new runs claim, work inside a run is only checked. */
class RunStartGuardsClipModeTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final StartContext CONTEXT = new StartContext(false);
    private static final List<WorkflowStep> STEPS = List.of(
            new WorkflowStep(UUID.randomUUID(), WORKFLOW, (short) 1, "Clip", "generate_video", null));
    private static final List<StepDef> DEFS = List.of(new StepDef(1, "Clip", "generate_video", null, null));
    private static final List<RunStep> RUN_STEPS = List.of(
            new RunStep(UUID.randomUUID(), UUID.randomUUID(), (short) 1, "generate_video"));

    private final List<ClipClaimMode> seen = new ArrayList<>();
    private boolean refuse;

    @Order(3)
    private final class Probe implements RunStartGuard {
        @Override
        public void check(UUID ownerId, UUID workflowId, List<StepDef> steps, StartContext context) {
            seen.add(ClipClaimMode.current());
            if (refuse) {
                throw new IllegalStateException("refused");
            }
        }
    }

    private RunStartGuards guards() {
        return new RunStartGuards(List.of(new Probe()));
    }

    @Test
    void aNewStartClaims() {
        guards().check(OWNER, WORKFLOW, STEPS, CONTEXT);
        assertThat(seen).containsExactly(ClipClaimMode.CLAIM);
    }

    @Test
    void aRedoOfRunStepsClaims() {
        guards().checkRunSubset(OWNER, WORKFLOW, RUN_STEPS, RUN_STEPS, CONTEXT);
        assertThat(seen).containsExactly(ClipClaimMode.CLAIM);
    }

    @Test
    void aRetryOverANewRunClaims() {
        guards().checkNewRunDefs(OWNER, WORKFLOW, DEFS, CONTEXT);
        assertThat(seen).containsExactly(ClipClaimMode.CLAIM);
    }

    @Test
    void aStepRetryInsideARunOnlyChecks() {
        guards().checkDefs(OWNER, WORKFLOW, DEFS, CONTEXT);
        assertThat(seen).containsExactly(ClipClaimMode.CHECK_ONLY);
    }

    @Test
    void aSingleStepRegenerateOnlyChecks() {
        guards().checkSingleStep(OWNER, WORKFLOW, STEPS, STEPS.getFirst(), CONTEXT);
        assertThat(seen).containsExactly(ClipClaimMode.CHECK_ONLY);
    }

    @Test
    void theModeIsClearedAfterTheChainAndAfterARefusal() {
        RunStartGuards guards = guards();
        guards.checkDefs(OWNER, WORKFLOW, DEFS, CONTEXT);
        assertThat(ClipClaimMode.current()).isEqualTo(ClipClaimMode.CLAIM);

        refuse = true;
        assertThatThrownBy(() -> guards.checkSingleStep(OWNER, WORKFLOW, STEPS, STEPS.getFirst(), CONTEXT))
                .isInstanceOf(IllegalStateException.class);
        assertThat(ClipClaimMode.current()).isEqualTo(ClipClaimMode.CLAIM);
    }

    @Test
    void theClipGuardRunsAfterTheCreditGuard() {
        assertThat(ClipProviderRunStartGuard.class.getAnnotation(Order.class).value())
                .isGreaterThan(CreditRunStartGuard.class.getAnnotation(Order.class).value());
    }
}
