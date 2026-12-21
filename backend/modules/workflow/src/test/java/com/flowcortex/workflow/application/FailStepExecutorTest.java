package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class FailStepExecutorTest {

    @Test
    void reportsMetadataAndThrowsSimulatedFailure() {
        FailStepExecutor executor = new FailStepExecutor();
        assertThat(executor.type()).isEqualTo("fail");
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.maxRuntime()).isEqualTo(FailStepExecutor.INLINE_MAX_RUNTIME);

        StepContext ctx = new StepContext(UUID.randomUUID(), UUID.randomUUID(), 1, "fail", (short) 1,
                "in", null, null);
        assertThatThrownBy(() -> executor.execute(ctx))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Simulated step failure");
    }
}
