package com.flowcortex.jobs.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.jobs.api.PublicationRetryPolicy;
import com.flowcortex.jobs.infrastructure.ScheduledJobRepository;
import com.flowcortex.jobs.infrastructure.ScheduledJobRepository.Outcome;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ClusterJobRunnerBranchesTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void registryRejectsNullNameNullOrNegativeIntervalAndInvalidLeases() {
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job(null, Duration.ofSeconds(5), Duration.ofSeconds(5)))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job("job.a", null, Duration.ofSeconds(5)))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job("job.a", Duration.ofSeconds(-1), Duration.ofSeconds(5)))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job("job.a", Duration.ofSeconds(5), null))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job("job.a", Duration.ofSeconds(5), Duration.ZERO))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new ClusterJobRegistry(List.of(job("job.a", Duration.ofSeconds(5), Duration.ofSeconds(-2)))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void runPassCatchesClaimExceptionAndStopsWhenClosing() {
        ClusterJobRegistry registry = new ClusterJobRegistry(List.of(job("job.x", Duration.ofSeconds(10), Duration.ofSeconds(30))));
        ScheduledJobRepository schedule = mock(ScheduledJobRepository.class);
        ClusterJobRunner runner = new ClusterJobRunner(registry, schedule, FIXED_CLOCK);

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
    void runPassLogsSucceededFailedAndReleaseFailureWhileHeld() {
        ScheduledJobRepository schedule = mock(ScheduledJobRepository.class);
        AtomicReference<ClusterJobRunner> runnerRef = new AtomicReference<>();

        ClusterJob succeedAndRelease = new ClusterJob() {
            @Override
            public String name() {
                return "job.ok";
            }

            @Override
            public Duration interval() {
                return Duration.ofSeconds(10);
            }

            @Override
            public void run() {
                runnerRef.get().release();
            }
        };
        ClusterJobRunner runner = new ClusterJobRunner(
                new ClusterJobRegistry(List.of(succeedAndRelease)), schedule, FIXED_CLOCK);
        runnerRef.set(runner);
        runner.register();
        when(schedule.claim(anyString(), any(), anyString(), any(), any())).thenReturn(true);
        doThrow(new RuntimeException("release error")).when(schedule).release(anyString(), any(), any());
        when(schedule.finish(eq("job.ok"), any(), any(), eq(Outcome.SUCCEEDED), eq(null))).thenReturn(true);

        runner.runPass();

        verify(schedule).release(eq("job.ok"), any(), any());
        verify(schedule).finish(eq("job.ok"), any(), any(), eq(Outcome.SUCCEEDED), eq(null));

        ClusterJob failingJob = new ClusterJob() {
            @Override
            public String name() {
                return "job.fail";
            }

            @Override
            public Duration interval() {
                return Duration.ofSeconds(10);
            }

            @Override
            public void run() {
                throw new IllegalStateException("job boom");
            }
        };
        ClusterJobRunner failingRunner = new ClusterJobRunner(
                new ClusterJobRegistry(List.of(failingJob)), schedule, FIXED_CLOCK);
        failingRunner.register();
        when(schedule.finish(eq("job.fail"), any(), any(), eq(Outcome.FAILED), eq("IllegalStateException")))
                .thenReturn(true);

        failingRunner.runPass();

        verify(schedule).finish(eq("job.fail"), any(), any(), eq(Outcome.FAILED), eq("IllegalStateException"));
    }

    @Test
    void releaseHandlesClosingDuringClaim() {
        ScheduledJobRepository schedule = mock(ScheduledJobRepository.class);
        ClusterJobRunner closingDuringRun = new ClusterJobRunner(
                new ClusterJobRegistry(List.of(job("job.mid", Duration.ofSeconds(10), Duration.ofSeconds(30)))),
                schedule, FIXED_CLOCK);
        closingDuringRun.register();
        when(schedule.claim(anyString(), any(), anyString(), any(), any())).thenAnswer(inv -> {
            closingDuringRun.release();
            return true;
        });
        closingDuringRun.runPass();

        verify(schedule).release(eq("job.mid"), any(), any());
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

    private static ClusterJob job(String name, Duration interval, Duration lease) {
        return new ClusterJob() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Duration interval() {
                return interval;
            }

            @Override
            public Duration lease() {
                return lease;
            }

            @Override
            public void run() {}
        };
    }
}
