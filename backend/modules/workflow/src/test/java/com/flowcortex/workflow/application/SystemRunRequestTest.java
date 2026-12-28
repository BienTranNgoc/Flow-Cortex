package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.ComposedVideoWorkflow;
import com.flowcortex.workflow.api.FilmWorkflow;
import com.flowcortex.workflow.api.SystemRunRequest;
import com.flowcortex.workflow.api.SystemRunRequest.Source;
import com.flowcortex.workflow.api.SystemRunRequest.Step;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SystemRunRequestTest {

    private static final Step ECHO = new Step("echo", "echo", null);

    @Test
    void bothSeededWorkflowsAreSystemMadeAndNoOtherIs() {
        assertThat(SystemWorkflows.isSystemMade(FilmWorkflow.ID)).isTrue();
        assertThat(SystemWorkflows.isSystemMade(ComposedVideoWorkflow.ID)).isTrue();
        assertThat(SystemWorkflows.isSystemMade(UUID.randomUUID())).isFalse();
        assertThat(SystemWorkflows.isSystemMade(null)).isFalse();
    }

    @Test
    void aSourceNameIsSafeAsAFileNameAndUsedOnce() {
        for (String name : new String[] {"", "../x", "A", "a b", "x".repeat(33)}) {
            assertThatThrownBy(() -> Source.upload(name, UUID.randomUUID()))
                    .as(name).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new SystemRunRequest("t", List.of(ECHO), null,
                List.of(Source.upload("a", UUID.randomUUID()), Source.upload("a", UUID.randomUUID()))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SystemRunRequest("t", List.of(), null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
