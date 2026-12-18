package com.flowcortex.jobs.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.jobs.api.PublicationRetryPolicy;
import com.flowcortex.jobs.infrastructure.ScheduledJobRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClusterJobRunnerBranchesTest {

    @Test
    void runPassCatchesClaimExceptionAndReleaseHandlesFailure() {
        ClusterJob job = new ClusterJob() {
            @Override
            public String name() {
                return "job.x";
            }

            @Override
            public Duration interval() {
                return Duration.ofSeconds(10);
            }

            @Override
            public void run() {}
        };
        ClusterJobRegistry registry = new ClusterJobRegistry(List.of(job));
        ScheduledJobRepository schedule = mock(ScheduledJobRepository.class);
        ClusterJobRunner runner = new ClusterJobRunner(
                registry, schedule, Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        new ClusterJobRunner(registry, schedule).release();

        runner.register();
        when(schedule.claim(anyString(), any(), anyString(), any(), any()))
                .thenThrow(new IllegalStateException("db error"));
        runner.runPass();

        runner.release();
        runner.runPass();

        verify(schedule).register(anyString(), any(), any());
    }

    @Test
    void releaseHandlesHeldClaimsAndExceptions() {
        ScheduledJobRepository schedule = mock(ScheduledJobRepository.class);
        ClusterJob slowJob = new ClusterJob() {
            @Override
            public String name() {
                return "job.slow";
            }

            @Override
            public Duration interval() {
                return Duration.ofSeconds(10);
            }

            @Override
            public void run() {}
        };
        ClusterJobRunner runner = new ClusterJobRunner(
                new ClusterJobRegistry(List.of(slowJob)),
                schedule,
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        runner.register();
        when(schedule.claim(anyString(), any(), anyString(), any(), any())).thenReturn(true);
        doThrow(new RuntimeException("release error")).when(schedule).release(anyString(), any(), any());

        ClusterJobRunner closingDuringRun = new ClusterJobRunner(
                new ClusterJobRegistry(List.of(new ClusterJob() {
                    @Override
                    public String name() {
                        return "job.mid";
                    }

                    @Override
                    public Duration interval() {
                        return Duration.ofSeconds(10);
                    }

                    @Override
                    public void run() {}
                })),
                schedule,
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        closingDuringRun.register();
        when(schedule.claim(anyString(), any(), anyString(), any(), any())).thenAnswer(inv -> {
            closingDuringRun.release();
            return true;
        });
        closingDuringRun.runPass();
    }

    @Test
    void jobsPropertiesValidatesPositivePollInterval() {
        JobsProperties valid = new JobsProperties(Duration.ofSeconds(5), new JobsProperties.Runner(true));
        assertThat(valid.pollInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(valid.runner().enabled()).isTrue();

        assertThatThrownBy(() -> new JobsProperties(Duration.ZERO, new JobsProperties.Runner(true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JobsProperties(Duration.ofSeconds(-1), new JobsProperties.Runner(false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void publicationRetryPolicyDefaultsAreSafe() {
        PublicationRetryPolicy policy = new PublicationRetryPolicy() {
            @Override
            public Class<?> eventType() {
                return Object.class;
            }

            @Override
            public int maxAttempts() {
                return 3;
            }

            @Override
            public Duration delayAfter(int attempts) {
                return Duration.ofSeconds(5);
            }
        };

        assertThat(policy.critical()).isFalse();
        assertThat(policy.describe(new Object())).isEmpty();
    }
}
