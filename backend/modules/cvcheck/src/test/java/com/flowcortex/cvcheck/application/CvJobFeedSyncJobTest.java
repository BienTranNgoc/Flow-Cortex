package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobFeedClient;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class CvJobFeedSyncJobTest {

    private static final Duration INTERVAL = Duration.ofDays(7);

    private static final JobPosting POSTING = new JobPosting("TopCV", "vn-1", "Java Developer", "VNG", "Hanoi", "", "",
            List.of(), "", "https://www.topcv.vn/viec-lam/vn-1", Instant.now());

    private final JobFeedClient feed = mock(JobFeedClient.class);
    private final CvJobPostingRepository repository = mock(CvJobPostingRepository.class);
    private final CvJobFeedSyncJob job = new CvJobFeedSyncJob(feed, repository, INTERVAL);

    @Test
    void theWeeklyRunFetchesARoleEvenThoughItsRowsAreStillFresh() {
        when(feed.configured()).thenReturn(true);
        when(repository.findDistinctRoleKeys(anyInt())).thenReturn(List.of("java developer"));
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt())).thenReturn(List.of(POSTING));
        when(feed.searchVietnamJobs("java developer", "Vietnam")).thenReturn(List.of(POSTING));

        job.run();

        verify(feed).searchVietnamJobs("java developer", "Vietnam");
        verify(repository).upsertForRole(eq("java developer"), eq(List.of(POSTING)), any());
        verify(repository, never()).findFreshByRoleKey(any(), any(), anyInt());
    }

    @Test
    void theWeeklyRunReadsTheRolesBeforeItPrunesAndPrunesAfterTheRefresh() {
        when(feed.configured()).thenReturn(true);
        when(repository.findDistinctRoleKeys(anyInt())).thenReturn(List.of("java developer"));
        when(feed.searchVietnamJobs(any(), any())).thenReturn(List.of(POSTING));

        job.run();

        InOrder order = inOrder(repository, feed);
        order.verify(repository).findDistinctRoleKeys(anyInt());
        order.verify(feed).searchVietnamJobs("java developer", "Vietnam");
        order.verify(repository).deleteStale(any());
    }

    @Test
    void withoutAProviderTheWeeklyRunOnlyPrunes() {
        when(feed.configured()).thenReturn(false);

        job.run();

        verify(repository).deleteStale(any());
        verify(feed, never()).searchVietnamJobs(any(), any());
        verify(repository, never()).findDistinctRoleKeys(anyInt());
    }

    @Test
    void anOnDemandLookupStillSkipsTheFetchWhenTheRoleIsFresh() {
        when(feed.configured()).thenReturn(true);
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt())).thenReturn(List.of(POSTING));

        List<JobPosting> postings = job.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi");

        assertThat(postings).containsExactly(POSTING);
        verify(feed, never()).searchVietnamJobs(any(), any());
    }

    @Test
    void aLookupWaitingOnAHeldStripeGivesUpAfterTheBoundAndReturnsWhatIsStored() throws Exception {
        CvJobFeedSyncJob bounded = new CvJobFeedSyncJob(feed, repository, INTERVAL, Duration.ofMillis(200));
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(feed.configured()).thenReturn(true);
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt()))
                .thenReturn(List.of(), List.of(POSTING));
        when(feed.searchVietnamJobs(any(), any())).thenAnswer(invocation -> {
            fetching.countDown();
            release.await();
            return List.of();
        });
        ExecutorService holder = Executors.newSingleThreadExecutor();
        try {
            holder.submit(() -> bounded.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi"));
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

            long started = System.nanoTime();
            List<JobPosting> postings = bounded.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi");
            Duration waited = Duration.ofNanos(System.nanoTime() - started);

            assertThat(postings).containsExactly(POSTING);
            assertThat(waited).isLessThan(Duration.ofSeconds(5));
            verify(feed, times(1)).searchVietnamJobs(any(), any());
        } finally {
            release.countDown();
            holder.shutdown();
        }
    }

    @Test
    void aWeeklyRefreshWaitingOnAHeldStripeSkipsTheRoleInsteadOfFetching() throws Exception {
        CvJobFeedSyncJob bounded = new CvJobFeedSyncJob(feed, repository, INTERVAL, Duration.ofMillis(200));
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(feed.configured()).thenReturn(true);
        when(repository.findDistinctRoleKeys(anyInt())).thenReturn(List.of("java developer"));
        when(feed.searchVietnamJobs(any(), any())).thenAnswer(invocation -> {
            fetching.countDown();
            release.await();
            return List.of();
        });
        ExecutorService holder = Executors.newSingleThreadExecutor();
        try {
            holder.submit(() -> bounded.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi"));
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

            bounded.run();

            verify(feed, times(1)).searchVietnamJobs(any(), any());
            verify(repository).deleteStale(any());
        } finally {
            release.countDown();
            holder.shutdown();
        }
    }

    @Test
    void theLeaseCoversTheWorstCaseOfEveryWeeklyRoleWaitingFetchingAndEmbedding() {
        assertThat(job.lease()).isEqualTo(Duration.ofMinutes(16));
    }

    @Test
    void embedAllCapsTheNumberOfEmbeddedPostingsPerSync() {
        when(feed.configured()).thenReturn(true);
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt())).thenReturn(List.of());

        List<JobPosting> fetched = new ArrayList<>();
        Instant now = Instant.now();
        for (int i = 0; i < 35; i++) {
            fetched.add(new JobPosting("TopCV", "vn-" + i, "Java Developer " + i, "VNG", "Hanoi",
                    "", "", List.of("Java"), "Backend", "https://ex/" + i, now));
        }
        when(feed.searchVietnamJobs("Java Developer", "Hanoi")).thenReturn(fetched);

        AtomicInteger embedCalls = new AtomicInteger();
        LlmEmbeddingClient embeddingClient = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                embedCalls.incrementAndGet();
                return Optional.of(new float[]{1.0f});
            }

            @Override
            public boolean configured() {
                return true;
            }
        };

        CvJobFeedSyncJob syncJob = new CvJobFeedSyncJob(feed, repository, embeddingClient, INTERVAL,
                Duration.ofSeconds(1));

        List<JobPosting> stored = syncJob.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi");

        assertThat(stored).hasSize(35);
        assertThat(embedCalls.get()).isEqualTo(30);
        assertThat(stored.subList(0, 30)).allSatisfy(p -> assertThat(p.embedding()).isNotNull());
        assertThat(stored.subList(30, 35)).allSatisfy(p -> assertThat(p.embedding()).isNull());
    }

    @Test
    void embedAllStopsEarlyWhenTimeBudgetExpires() {
        when(feed.configured()).thenReturn(true);
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt())).thenReturn(List.of());

        List<JobPosting> fetched = new ArrayList<>();
        Instant now = Instant.now();
        for (int i = 0; i < 6; i++) {
            fetched.add(new JobPosting("TopCV", "tb-" + i, "Java Dev " + i, "VNG", "Hanoi",
                    "", "", List.of("Java"), "Backend", "https://ex/" + i, now));
        }
        when(feed.searchVietnamJobs("Java Developer", "Hanoi")).thenReturn(fetched);

        AtomicLong fakeClockNanos = new AtomicLong(1_000_000L);
        AtomicInteger embedCalls = new AtomicInteger();
        LlmEmbeddingClient slowEmbedding = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                embedCalls.incrementAndGet();
                fakeClockNanos.addAndGet(Duration.ofSeconds(6).toNanos());
                return Optional.of(new float[]{1.0f});
            }

            @Override
            public boolean configured() {
                return true;
            }
        };

        CvJobFeedSyncJob syncJob = new CvJobFeedSyncJob(feed, repository, slowEmbedding, INTERVAL,
                Duration.ofSeconds(1), Duration.ofSeconds(10), fakeClockNanos::get);

        List<JobPosting> stored = syncJob.fetchAndStoreForRole("java developer", "Java Developer", "Hanoi");

        assertThat(stored).hasSize(6);
        assertThat(embedCalls.get()).isEqualTo(2);
        assertThat(stored.subList(0, 2)).allSatisfy(p -> assertThat(p.embedding()).isNotNull());
        assertThat(stored.subList(2, 6)).allSatisfy(p -> assertThat(p.embedding()).isNull());
    }

    @Test
    void exposesMetadataAndHandlesUnconfiguredOrEmptyFetchAndExistingEmbeddings() {
        assertThat(job.name()).isEqualTo("cvcheck.job-feed-sync");
        assertThat(job.interval()).isEqualTo(INTERVAL);

        when(feed.configured()).thenReturn(false);
        assertThat(job.providerConfigured()).isFalse();
        assertThat(job.fetchAndStoreForRole("java", "Java", "Hanoi")).isEmpty();

        when(feed.configured()).thenReturn(true);
        assertThat(job.providerConfigured()).isTrue();
        when(repository.findFreshByRoleKey(eq("java"), any(), anyInt())).thenReturn(List.of());
        when(feed.searchVietnamJobs("Java", "Hanoi")).thenReturn(List.of());
        assertThat(job.fetchAndStoreForRole("java", "Java", "Hanoi")).isEmpty();
        verify(repository, never()).upsertForRole(eq("java"), any(), any());

        JobPosting preEmbedded = new JobPosting("TopCV", "e-1", "Java", "VNG", "Hanoi",
                "", "", List.of("Java"), "Backend", "https://ex/1", Instant.now(), new float[]{0.5f});
        LlmEmbeddingClient emptyEmbedder = new LlmEmbeddingClient() {
            @Override
            public Optional<float[]> embed(String text, String taskType) {
                return Optional.empty();
            }

            @Override
            public boolean configured() {
                return true;
            }
        };
        CvJobFeedSyncJob withEmbedder = new CvJobFeedSyncJob(feed, repository, emptyEmbedder, INTERVAL);
        when(feed.searchVietnamJobs("Java", "Hanoi")).thenReturn(List.of(preEmbedded, POSTING));
        List<JobPosting> result = withEmbedder.fetchAndStoreForRole("java", "Java", "Hanoi");
        assertThat(result).hasSize(2);
        assertThat(result.get(0).embedding()).containsExactly(0.5f);
        assertThat(result.get(1).embedding()).isNull();
    }
}
