package com.flowcortex.cvcheck.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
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
import java.util.UUID;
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
    void theLeaseCoversTheWorstCaseOfEveryWeeklyRoleWaitingFetchingAndEmbeddingAndTheStalePass() {
        assertThat(job.lease()).isEqualTo(Duration.ofMinutes(16).plus(CvJobFeedSyncJob.EMBED_BUDGET));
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

            @Override
            public String model() {
                return "test-embedding";
            }
        };

        CvJobFeedSyncJob syncJob = new CvJobFeedSyncJob(feed, repository, embeddingClient, INTERVAL,
                Duration.ofSeconds(1), CvJobFeedSyncJob.EMBED_BUDGET, System::nanoTime);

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

            @Override
            public String model() {
                return "test-embedding";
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

            @Override
            public String model() {
                return "test-embedding";
            }
        };
        CvJobFeedSyncJob withEmbedder = new CvJobFeedSyncJob(feed, repository, emptyEmbedder, INTERVAL);
        when(feed.searchVietnamJobs("Java", "Hanoi")).thenReturn(List.of(preEmbedded, POSTING));
        List<JobPosting> result = withEmbedder.fetchAndStoreForRole("java", "Java", "Hanoi");
        assertThat(result).hasSize(2);
        assertThat(result.get(0).embedding()).containsExactly(0.5f);
        assertThat(result.get(1).embedding()).isNull();
    }

    private static final String MODEL = "test-embedding";

    private static final float[] VECTOR = new float[]{0.6f, 0.8f};

    /**
     * A batching embedding client of {@link #MODEL}: records each batch's size, moves the fake clock on by
     * {@code perBatch} for each batch, and answers {@link #VECTOR} for every text, or nothing when it fails.
     */
    private static final class BatchingEmbedder implements LlmEmbeddingClient {

        private final int batchSize;
        private final boolean fails;
        private final AtomicLong clock;
        private final Duration perBatch;
        private final List<Integer> batches = new ArrayList<>();

        BatchingEmbedder(int batchSize, boolean fails, AtomicLong clock, Duration perBatch) {
            this.batchSize = batchSize;
            this.fails = fails;
            this.clock = clock;
            this.perBatch = perBatch;
        }

        @Override
        public Optional<float[]> embed(String text, String taskType) {
            throw new AssertionError("the sync embeds through embedAll");
        }

        @Override
        public List<Optional<float[]>> embedAll(List<String> texts, String taskType) {
            assertThat(texts.size()).isLessThanOrEqualTo(batchSize);
            assertThat(taskType).isEqualTo(CvRagRetriever.TASK_DOCUMENT);
            batches.add(texts.size());
            clock.addAndGet(perBatch.toNanos());
            return texts.stream().map(t -> fails ? Optional.<float[]>empty() : Optional.of(VECTOR)).toList();
        }

        @Override
        public int batchSize() {
            return batchSize;
        }

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public String model() {
            return MODEL;
        }
    }

    private static List<JobPosting> postings(String prefix, int count) {
        List<JobPosting> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new JobPosting("TopCV", prefix + i, "Java Developer " + i, "VNG", "Hanoi", "", "",
                    List.of("Java"), "Backend", "https://ex/" + prefix + i, Instant.now()));
        }
        return out;
    }

    private static List<CvJobPostingRepository.StalePosting> stale(int count) {
        List<CvJobPostingRepository.StalePosting> out = new ArrayList<>();
        for (JobPosting p : postings("st-", count)) {
            out.add(new CvJobPostingRepository.StalePosting(UUID.randomUUID(),
                    p.withEmbedding(new float[]{1f, 0f, 0f}, "gemini-embedding-001")));
        }
        return out;
    }

    private CvJobFeedSyncJob withEmbedder(BatchingEmbedder embedder, AtomicLong clock) {
        return new CvJobFeedSyncJob(feed, repository, embedder, INTERVAL, Duration.ofSeconds(1),
                Duration.ofSeconds(10), clock::get);
    }

    @Test
    void newPostingsAreEmbeddedInBatchesAndTaggedWithTheModel() {
        when(feed.configured()).thenReturn(true);
        when(repository.findFreshByRoleKey(eq("java developer"), any(), anyInt())).thenReturn(List.of());
        when(feed.searchVietnamJobs("Java Developer", "Hanoi")).thenReturn(postings("b-", 5));
        AtomicLong clock = new AtomicLong();
        BatchingEmbedder embedder = new BatchingEmbedder(2, false, clock, Duration.ofSeconds(1));

        List<JobPosting> stored = withEmbedder(embedder, clock)
                .fetchAndStoreForRole("java developer", "Java Developer", "Hanoi");

        assertThat(embedder.batches).containsExactly(2, 2, 1);
        assertThat(stored).hasSize(5).allSatisfy(p -> {
            assertThat(p.embedding()).containsExactly(VECTOR);
            assertThat(p.embeddingModel()).isEqualTo(MODEL);
        });
        verify(repository).upsertForRole(eq("java developer"), eq(stored), any());
    }

    @Test
    void theWeeklyRunReembedsStalePostingsInBatchesWithinTheCap() {
        when(feed.configured()).thenReturn(false);
        List<CvJobPostingRepository.StalePosting> rows = stale(3);
        when(repository.findStale(MODEL, CvJobFeedSyncJob.MAX_EMBED_PER_SYNC)).thenReturn(rows);
        when(repository.updateEmbedding(any(), any(), any())).thenReturn(1);
        AtomicLong clock = new AtomicLong();
        BatchingEmbedder embedder = new BatchingEmbedder(2, false, clock, Duration.ofSeconds(1));

        withEmbedder(embedder, clock).run();

        assertThat(embedder.batches).containsExactly(2, 1);
        for (CvJobPostingRepository.StalePosting row : rows) {
            verify(repository).updateEmbedding(row.id(), VECTOR, MODEL);
        }
        verify(repository, times(1)).findStale(MODEL, CvJobFeedSyncJob.MAX_EMBED_PER_SYNC);
    }

    @Test
    void theStalePassReadsTheNextPageAfterAFullOne() {
        when(feed.configured()).thenReturn(false);
        int cap = CvJobFeedSyncJob.MAX_EMBED_PER_SYNC;
        List<CvJobPostingRepository.StalePosting> full = stale(cap);
        List<CvJobPostingRepository.StalePosting> rest = stale(10);
        when(repository.findStale(MODEL, cap)).thenReturn(full, rest);
        when(repository.updateEmbedding(any(), any(), any())).thenReturn(1);
        AtomicLong clock = new AtomicLong();
        BatchingEmbedder embedder = new BatchingEmbedder(16, false, clock, Duration.ZERO);

        withEmbedder(embedder, clock).run();

        verify(repository, times(cap + 10)).updateEmbedding(any(), eq(VECTOR), eq(MODEL));
        verify(repository, times(2)).findStale(MODEL, cap);
    }

    @Test
    void theStalePassStopsWhenTheBudgetEnds() {
        when(feed.configured()).thenReturn(false);
        List<CvJobPostingRepository.StalePosting> rows = stale(5);
        when(repository.findStale(MODEL, CvJobFeedSyncJob.MAX_EMBED_PER_SYNC)).thenReturn(rows);
        when(repository.updateEmbedding(any(), any(), any())).thenReturn(1);
        AtomicLong clock = new AtomicLong();
        BatchingEmbedder embedder = new BatchingEmbedder(2, false, clock, Duration.ofSeconds(6));

        withEmbedder(embedder, clock).run();

        assertThat(embedder.batches).containsExactly(2, 2);
        verify(repository, times(4)).updateEmbedding(any(), eq(VECTOR), eq(MODEL));
        verify(repository, never()).updateEmbedding(eq(rows.get(4).id()), any(), any());
        verify(repository, times(1)).findStale(any(), anyInt());
        verify(repository).deleteStale(any());
    }

    @Test
    void anEmbedFailureStoresPostingsWithoutAVectorAndTheSyncFinishes() {
        when(feed.configured()).thenReturn(true);
        when(repository.findDistinctRoleKeys(anyInt())).thenReturn(List.of("java developer"));
        when(feed.searchVietnamJobs("java developer", "Vietnam")).thenReturn(postings("f-", 3));
        when(repository.findStale(MODEL, CvJobFeedSyncJob.MAX_EMBED_PER_SYNC)).thenReturn(stale(2));
        AtomicLong clock = new AtomicLong();
        BatchingEmbedder embedder = new BatchingEmbedder(16, true, clock, Duration.ofSeconds(1));

        withEmbedder(embedder, clock).run();

        verify(repository).upsertForRole(eq("java developer"), argThat(stored ->
                stored.size() == 3 && stored.stream()
                        .allMatch(p -> p.embedding() == null && p.embeddingModel() == null)), any());
        verify(repository, never()).updateEmbedding(any(), any(), any());
        verify(repository, times(1)).findStale(any(), anyInt());
        verify(repository).deleteStale(any());
    }
}
