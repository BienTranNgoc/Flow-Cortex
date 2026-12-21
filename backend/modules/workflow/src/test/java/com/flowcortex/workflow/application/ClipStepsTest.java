package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClipStepsTest {

    private static final StepDef TEXT = new StepDef(1, "script", "llm.text", null, null);
    private static final StepDef CLIP = new StepDef(2, "clip", "generate_video", null, null);

    private final Map<UUID, List<StepDef>> workflows = new HashMap<>();

    private static StepDef call(UUID target) {
        return new StepDef(3, "call", "workflow.call", "{\"workflowId\":\"" + target + "\"}", null);
    }

    private boolean any(List<StepDef> steps) {
        return ClipSteps.any(steps, id -> workflows.getOrDefault(id, List.of()));
    }

    @Test
    void aDirectClipStepCounts() {
        assertThat(any(List.of(TEXT, CLIP))).isTrue();
        assertThat(any(List.of(TEXT))).isFalse();
    }

    @Test
    void anIterateStepWithAClipChildCounts() {
        StepDef iterate = new StepDef(1, "each", "iterate",
                "{\"child\":{\"type\":\"generate_video\"},\"maxItems\":2}", null);
        assertThat(any(List.of(iterate))).isTrue();
    }

    @Test
    void aCallToAWorkflowWithAClipStepCounts() {
        UUID callee = UUID.randomUUID();
        workflows.put(callee, List.of(TEXT, CLIP));
        assertThat(any(List.of(TEXT, call(callee)))).isTrue();
    }

    @Test
    void aCallToATextOnlyOrUnknownWorkflowDoesNotCount() {
        UUID textOnly = UUID.randomUUID();
        workflows.put(textOnly, List.of(TEXT));
        assertThat(any(List.of(call(textOnly)))).isFalse();
        assertThat(any(List.of(call(UUID.randomUUID())))).isFalse();
    }

    @Test
    void aCallWithAnUnreadableConfigDoesNotCount() {
        assertThat(any(List.of(new StepDef(1, "call", "workflow.call", "nope", null)))).isFalse();
    }

    @Test
    void aNestedCallWithinTheCallDepthLimitCounts() {
        UUID middle = UUID.randomUUID();
        UUID leaf = UUID.randomUUID();
        workflows.put(middle, List.of(call(leaf)));
        workflows.put(leaf, List.of(CLIP));
        assertThat(any(List.of(call(middle)))).isTrue();
    }

    @Test
    void aClipBeyondTheCallDepthLimitDoesNotCountBecauseTheCallWouldBeRefused() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        workflows.put(first, List.of(call(second)));
        workflows.put(second, List.of(call(third)));
        workflows.put(third, List.of(CLIP));
        assertThat(any(List.of(call(first)))).isFalse();
    }

    @Test
    void callsThatLoopTerminateWithoutAClip() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        workflows.put(a, List.of(call(b)));
        workflows.put(b, List.of(call(a)));
        assertThat(any(List.of(call(a)))).isFalse();
    }
}
