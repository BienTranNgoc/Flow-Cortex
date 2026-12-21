package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.flowcortex.workflow.api.IterateStepConfig;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IterateStepExecutorTest {

    private RunStepRepository runSteps;
    private IterateStepExecutor executor;

    @BeforeEach
    void setUp() {
        runSteps = mock(RunStepRepository.class);
        executor = new IterateStepExecutor(runSteps);
    }

    @Test
    void reportsTypeModeAndZeroMaxRuntime() {
        assertThat(executor.type()).isEqualTo(IterateStepConfig.TYPE);
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.FANOUT);
        assertThat(executor.maxRuntime()).isEqualTo(Duration.ZERO);
    }
}
