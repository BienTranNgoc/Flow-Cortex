package com.flowcortex.film.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.film.infrastructure.FilmStore;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class FilmRunnerAndListenerTest {

    @Test
    void runnerDeduplicatesConcurrentWritesAdvancesAfterScriptAndReleasesOnStop() throws Exception {
        FilmDrafting drafting = mock(FilmDrafting.class);
        FilmDriver driver = mock(FilmDriver.class);
        FilmRunner runner = new FilmRunner(drafting, driver);
        try {
            UUID filmId = UUID.randomUUID();
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch advanced = new CountDownLatch(1);

            when(drafting.write(filmId)).thenAnswer(invocation -> {
                entered.countDown();
                release.await(5, TimeUnit.SECONDS);
                return FilmDrafting.Result.WRITTEN;
            });
            doAnswer(invocation -> {
                advanced.countDown();
                return null;
            }).when(driver).advance(filmId);

            runner.write(filmId);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            // Duplicate call while the first write is active must be ignored.
            runner.write(filmId);
            release.countDown();
            assertThat(advanced.await(5, TimeUnit.SECONDS)).isTrue();

            verify(drafting).write(filmId);
            verify(driver).advance(filmId);

            UUID failedFilm = UUID.randomUUID();
            AtomicInteger failedCalls = new AtomicInteger();
            CountDownLatch secondWriteStarted = new CountDownLatch(1);
            when(drafting.write(failedFilm)).thenAnswer(invocation -> {
                if (failedCalls.incrementAndGet() >= 2) {
                    secondWriteStarted.countDown();
                }
                return FilmDrafting.Result.FAILED;
            });
            runner.write(failedFilm);
            // A second write is only accepted after the first completes its try/finally block.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!secondWriteStarted.await(10, TimeUnit.MILLISECONDS) && System.nanoTime() < deadline) {
                runner.write(failedFilm);
            }
            assertThat(secondWriteStarted.getCount()).isZero();
            verify(driver, never()).advance(failedFilm);

            UUID crashingFilm = UUID.randomUUID();
            CountDownLatch crashed = new CountDownLatch(1);
            doAnswer(invocation -> {
                crashed.countDown();
                throw new IllegalStateException("boom");
            }).when(driver).advance(crashingFilm);
            runner.advance(crashingFilm);
            assertThat(crashed.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            runner.stop();
        }
        verify(drafting).releaseAll();
    }

    @Test
    void listenerAdvancesEveryFilmAwaitingCompletedRun() {
        FilmStore store = mock(FilmStore.class);
        FilmRunner runner = mock(FilmRunner.class);
        FilmRunListener listener = new FilmRunListener(store, runner);

        UUID ownerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID filmA = UUID.randomUUID();
        UUID filmB = UUID.randomUUID();
        when(store.findAwaiting(ownerId, runId)).thenReturn(List.of(filmA, filmB));

        listener.on(new WorkflowRunCompleted(runId, ownerId));

        verify(runner).advance(filmA);
        verify(runner).advance(filmB);
    }
}
