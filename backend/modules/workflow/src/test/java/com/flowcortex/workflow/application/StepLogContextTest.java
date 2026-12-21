package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class StepLogContextTest {

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void setsAndRestoresMdcForRunAndNestedStepContexts() {
        UUID outerRun = UUID.randomUUID();
        UUID innerRun = UUID.randomUUID();
        UUID stepId = UUID.randomUUID();

        try (StepLogContext runCtx = StepLogContext.run(outerRun)) {
            assertThat(MDC.get(StepLogContext.RUN_ID)).isEqualTo(outerRun.toString());
            assertThat(MDC.get(StepLogContext.RUN_STEP_ID)).isNull();

            try (StepLogContext remote = StepLogContext.step(innerRun, stepId, true, 2, 3)) {
                assertThat(MDC.get(StepLogContext.RUN_ID)).isEqualTo(innerRun.toString());
                assertThat(MDC.get(StepLogContext.RUN_STEP_ID)).isEqualTo(stepId.toString());
                assertThat(MDC.get(StepLogContext.JOB_ID)).isEqualTo(stepId.toString());
                assertThat(MDC.get(StepLogContext.ATTEMPT)).isEqualTo("2");
                assertThat(MDC.get(StepLogContext.DELIVERY_COUNT)).isEqualTo("3");
            }

            assertThat(MDC.get(StepLogContext.RUN_ID)).isEqualTo(outerRun.toString());
            assertThat(MDC.get(StepLogContext.RUN_STEP_ID)).isNull();
            assertThat(MDC.get(StepLogContext.JOB_ID)).isNull();
            assertThat(MDC.get(StepLogContext.ATTEMPT)).isNull();
            assertThat(MDC.get(StepLogContext.DELIVERY_COUNT)).isNull();

            try (StepLogContext inline = StepLogContext.step(outerRun, stepId, false, null, null)) {
                assertThat(MDC.get(StepLogContext.JOB_ID)).isNull();
                assertThat(MDC.get(StepLogContext.ATTEMPT)).isNull();
                assertThat(MDC.get(StepLogContext.DELIVERY_COUNT)).isNull();
            }
        }

        assertThat(MDC.get(StepLogContext.RUN_ID)).isNull();
    }
}
