package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The bounds of an {@code image.gen} step: the run deadline and the queue wait. The full-pool case is in {@code RunAdvancerTest}. */
class ImageGenStepExecutorPoolTest {

    private static final Duration LEASE = Duration.ofSeconds(120);

    private final ImageGenFixtures fixtures = new ImageGenFixtures();

    @Test
    void theRunBoundIsTheImageDeadlinePlusTwoMinutes() {
        when(fixtures.images.worstCase()).thenReturn(Duration.ofSeconds(300));

        assertThat(fixtures.executor().maxRuntime()).isEqualTo(Duration.ofSeconds(420));

        when(fixtures.images.worstCase()).thenReturn(Duration.ofSeconds(600));

        assertThat(fixtures.executor().maxRuntime()).isEqualTo(Duration.ofSeconds(720));
    }

    @Test
    void theQueueWaitIsTheLeasePlusTheDrainTimeOfTheLongestProviderPoolType() {
        // the pool of the test settings has 4 threads and a queue of 4: one round of the longest step
        ImageGenStepExecutor executor = fixtures.executor();

        assertThat(executor.queueTimeout(LEASE)).isEqualTo(LEASE.plus(Duration.ofSeconds(720)));

        StepExecutor longer = mock(StepExecutor.class);
        when(longer.pool()).thenReturn(StepExecutor.Pool.PROVIDER);
        when(longer.maxRuntime()).thenReturn(Duration.ofMinutes(30));
        StepExecutor shared = mock(StepExecutor.class);
        when(shared.pool()).thenReturn(StepExecutor.Pool.SHARED);
        when(shared.maxRuntime()).thenReturn(Duration.ofHours(5));
        when(fixtures.others.stream()).thenAnswer(call -> Stream.of(longer, shared));

        assertThat(executor.queueTimeout(LEASE)).isEqualTo(LEASE.plus(Duration.ofMinutes(30)));
    }

    @Test
    void theStepRunsOnTheProviderPoolNotTheSharedOne() {
        assertThat(fixtures.executor().pool()).isEqualTo(StepExecutor.Pool.PROVIDER);
    }
}
