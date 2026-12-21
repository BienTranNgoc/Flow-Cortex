package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class EchoStepExecutorTest {

    @Test
    void reportsMetadataAndReturnsInputVerbatim() {
        EchoStepExecutor executor = new EchoStepExecutor();
        assertThat(executor.type()).isEqualTo("echo");
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.maxRuntime()).isEqualTo(FailStepExecutor.INLINE_MAX_RUNTIME);

        StepContext ctx = new StepContext(UUID.randomUUID(), UUID.randomUUID(), 1, "echo", (short) 1,
                "hello world", null, null);
        assertThat(executor.execute(ctx)).isEqualTo("hello world");
    }
}
