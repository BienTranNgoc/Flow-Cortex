package com.flowcortex.chat.tools;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.chat.tools.ToolDecision.RefuseReason;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The order of the decision: refuse, then fix_params, then estimate_required, then pause, then run. */
class ToolDeciderTest {

    private static final ChatSurface SURFACE = ChatSurface.MEMBER_CHAT;
    private static final String NEEDS_NAME = "{\"type\":\"OBJECT\",\"properties\":{\"name\":{\"type\":\"STRING\"}},"
            + "\"required\":[\"name\"]}";

    private static ToolDescriptor tool(String name, ToolRisk risk, boolean approval, ToolPermission permission) {
        return new ToolDescriptor(name, "d", NEEDS_NAME, risk, approval, permission);
    }

    private final ToolRegistry registry = new ToolRegistry(List.of(
            tool("read_it", ToolRisk.READ, false, ToolPermission.MODEL),
            tool("write_it", ToolRisk.WRITE, true, ToolPermission.MODEL),
            tool("spend_it", ToolRisk.SPEND, true, ToolPermission.MODEL),
            tool("server_it", ToolRisk.READ, false, ToolPermission.SERVER_ONLY),
            tool("hidden_it", ToolRisk.READ, false, ToolPermission.MODEL)));
    private final SurfaceProfiles profiles = new SurfaceProfiles(registry, List.of(new SurfaceProfile(SURFACE,
            List.of("read_it", "write_it", "spend_it"), 6)));
    private final ToolDecider decider = new ToolDecider(registry, profiles);

    private ToolDecision decide(String name, String args) {
        return decider.decide(SURFACE, name, args, false, 0);
    }

    @Test
    void aForbiddenNameIsRefusedBeforeAnythingElse() {
        assertThat(decide("start_run", "{}")).isEqualTo(new ToolDecision.Refuse(RefuseReason.FORBIDDEN));
        assertThat(decide("Run_Workflow", "not json")).isEqualTo(new ToolDecision.Refuse(RefuseReason.FORBIDDEN));
    }

    @Test
    void anUnknownOrNullNameIsRefused() {
        assertThat(decide("ghost", "{}")).isEqualTo(new ToolDecision.Refuse(RefuseReason.UNKNOWN));
        assertThat(decide(null, "{}")).isEqualTo(new ToolDecision.Refuse(RefuseReason.UNKNOWN));
    }

    @Test
    void aServerOnlyToolIsRefusedEvenWithValidArguments() {
        assertThat(decide("server_it", "{\"name\":\"x\"}"))
                .isEqualTo(new ToolDecision.Refuse(RefuseReason.SERVER_ONLY));
    }

    @Test
    void aToolTheSurfaceDoesNotOfferIsRefusedBeforeItsArgumentsAreLookedAt() {
        assertThat(decide("hidden_it", "{}")).isEqualTo(new ToolDecision.Refuse(RefuseReason.NOT_ALLOWED));
    }

    @Test
    void invalidArgumentsAreFixParamsWithTheProblems() {
        ToolDecision decision = decide("read_it", "{}");

        assertThat(decision).isInstanceOfSatisfying(ToolDecision.FixParams.class, fix ->
                assertThat(fix.problems()).extracting(ParamValidator.Problem::path).containsExactly("$.name"));
        assertThat(decision.outcome()).isEqualTo("fix_params");
    }

    @Test
    void aToolWithTwoInvalidCallsAlreadyIsRefusedWithoutValidatingAgain() {
        assertThat(decider.decide(SURFACE, "read_it", "{}", false, 2))
                .isEqualTo(new ToolDecision.Refuse(RefuseReason.TOO_MANY_INVALID));
        assertThat(decider.decide(SURFACE, "read_it", "{\"name\":\"ok\"}", false, 2))
                .isEqualTo(new ToolDecision.Refuse(RefuseReason.TOO_MANY_INVALID));
        assertThat(decider.decide(SURFACE, "read_it", "{}", false, 1)).isInstanceOf(ToolDecision.FixParams.class);
    }

    @Test
    void aSpendToolWithoutAnEstimateNeedsOneBeforeItPausesAndWithOneItPauses() {
        assertThat(decider.decide(SURFACE, "spend_it", "{\"name\":\"x\"}", false, 0))
                .isEqualTo(new ToolDecision.EstimateRequired());
        assertThat(decider.decide(SURFACE, "spend_it", "{\"name\":\"x\"}", true, 0))
                .isEqualTo(new ToolDecision.Pause());
        assertThat(decider.decide(SURFACE, "spend_it", "{}", false, 0)).isInstanceOf(ToolDecision.FixParams.class);
    }

    @Test
    void aToolThatNeedsApprovalPausesAndAnyOtherRuns() {
        assertThat(decide("write_it", "{\"name\":\"x\"}")).isEqualTo(new ToolDecision.Pause());
        assertThat(decide("read_it", "{\"name\":\"x\"}")).isEqualTo(new ToolDecision.Run());
    }

    @Test
    void everyDecisionHasItsLogWord() {
        assertThat(new ToolDecision.Refuse(RefuseReason.NOT_ALLOWED).outcome()).isEqualTo("not_allowed");
        assertThat(new ToolDecision.Refuse(RefuseReason.UNKNOWN).outcome()).isEqualTo("unknown");
        assertThat(new ToolDecision.EstimateRequired().outcome()).isEqualTo("estimate_required");
        assertThat(new ToolDecision.Pause().outcome()).isEqualTo("pause");
        assertThat(new ToolDecision.Run().outcome()).isEqualTo("run");
    }
}
