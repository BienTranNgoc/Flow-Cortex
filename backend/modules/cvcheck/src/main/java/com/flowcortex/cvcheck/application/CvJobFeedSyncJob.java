package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository.StalePosting;
import com.flowcortex.cvcheck.infrastructure.JobFeedClient;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.llm.api.LlmEmbeddingClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class CvJobFeedSyncJob implements ClusterJob {

    private static final Logger LOG = LoggerFactory.getLogger(CvJobFeedSyncJob.class);
    private static final int MAX_WEEKLY_ROLES = 12;
    private static final int LOCK_STRIPES = 64;
    static final int MAX_EMBED_PER_SYNC = 30;
    static final Duration EMBED_BUDGET = Duration.ofSeconds(15);

    private static final LlmEmbeddingClient NOOP_EMBEDDING = new LlmEmbeddingClient() {
        @Override
        public Optional<float[]> embed(String text, String taskType) {
            return Optional.empty();
        }

        @Override
        public boolean configured() {
            return false;
        }

        @Override
        public String model() {
            return "";
        }
    };

    private final JobFeedClient feedClient;
    private final CvJobPostingRepository repository;
    private final LlmEmbeddingClient embeddingClient;
    private final Duration interval;
    private final Duration lockWait;
    private final Duration embedBudget;
    private final LongSupplier nanoClock;
    private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

    @Autowired
    CvJobFeedSyncJob(
            JobFeedClient feedClient,
            CvJobPostingRepository repository,
            LlmEmbeddingClient embeddingClient,
            @Value("${flowcortex.cvcheck.job-sync-interval:P7D}") Duration interval,
            @Value("${flowcortex.cvcheck.embed-budget:PT15S}") Duration embedBudget) {
        this(feedClient, repository, embeddingClient, interval, JobFeedClient.FEED_BUDGET, embedBudget,
                System::nanoTime);
    }

    CvJobFeedSyncJob(JobFeedClient feedClient, CvJobPostingRepository repository, Duration interval) {
        this(feedClient, repository, NOOP_EMBEDDING, interval);
    }

    CvJobFeedSyncJob(JobFeedClient feedClient, CvJobPostingRepository repository, Duration interval,
            Duration lockWait) {
        this(feedClient, repository, NOOP_EMBEDDING, interval, lockWait, EMBED_BUDGET, System::nanoTime);
    }

    CvJobFeedSyncJob(
            JobFeedClient feedClient,
            CvJobPostingRepository repository,
            LlmEmbeddingClient embeddingClient,
            Duration interval) {
        this(feedClient, repository, embeddingClient, interval, EMBED_BUDGET);
    }

    CvJobFeedSyncJob(
            JobFeedClient feedClient,
            CvJobPostingRepository repository,
            LlmEmbeddingClient embeddingClient,
            Duration interval,
            Duration lockWait,
            Duration embedBudget,
            LongSupplier nanoClock) {
        this.feedClient = feedClient;
        this.repository = repository;
        this.embeddingClient = embeddingClient;
        this.interval = interval;
        this.lockWait = lockWait;
        this.embedBudget = embedBudget;
        this.nanoClock = nanoClock;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    @Override
    public String name() {
        return "cvcheck.job-feed-sync";
    }

    @Override
    public Duration interval() {
        return interval;
    }

    /** Every weekly role waiting, fetching and embedding, then the stale re-embed pass, plus a minute. */
    @Override
    public Duration lease() {
        return lockWait.plus(JobFeedClient.FEED_BUDGET).plus(embedBudget)
                .multipliedBy(MAX_WEEKLY_ROLES).plus(embedBudget).plusMinutes(1);
    }

    public Duration refreshWindow() {
        return interval;
    }

    public boolean providerConfigured() {
        return feedClient.configured();
    }

    @Override
    public void run() {
        Instant now = Instant.now();
        boolean configured = feedClient.configured();
        List<String> roles = configured ? repository.findDistinctRoleKeys(MAX_WEEKLY_ROLES) : List.of();
        int total = 0;
        for (String roleKey : roles) {
            total += fetchAndStore(roleKey, roleKey, "Vietnam", true).size();
        }
        int pruned = repository.deleteStale(now.minus(interval));
        int reembedded = reembedStale();
        LOG.info("cvcheck.job_feed_sync configured={} roles={} refreshed={} pruned={} reembedded={}", configured,
                roles.size(), total, pruned, reembedded);
    }

    public List<JobPosting> fetchAndStoreForRole(String roleKey, String roleQuery, String location) {
        return fetchAndStore(roleKey, roleQuery, location, false);
    }

    private List<JobPosting> fetchAndStore(String roleKey, String roleQuery, String location, boolean refresh) {
        if (!feedClient.configured()) {
            return List.of();
        }
        ReentrantLock lock = locks[Math.floorMod(roleKey.hashCode(), locks.length)];
        if (!acquire(lock)) {
            LOG.warn("cvcheck.job_feed_lock_timeout roleKey={} refresh={}", roleKey, refresh);
            return refresh ? List.of() : repository.findFreshByRoleKey(roleKey, Instant.now().minus(interval), 30);
        }
        try {
            Instant now = Instant.now();
            if (!refresh) {
                List<JobPosting> existing = repository.findFreshByRoleKey(roleKey, now.minus(interval), 30);
                if (!existing.isEmpty()) {
                    return existing;
                }
            }
            List<JobPosting> fetched = feedClient.searchVietnamJobs(roleQuery, location);
            if (!fetched.isEmpty()) {
                List<JobPosting> embedded = embedAll(fetched);
                repository.upsertForRole(roleKey, embedded, now);
                LOG.info("cvcheck.job_feed_role_sync roleKey={} fetched={}", roleKey, embedded.size());
                return embedded;
            }
            return fetched;
        } finally {
            lock.unlock();
        }
    }

    /**
     * The postings with a vector of the configured model for those without one, at most
     * {@link #MAX_EMBED_PER_SYNC} of them, in batches of the client's size, until the embed budget ends. A posting
     * whose embedding fails stays without a vector.
     */
    private List<JobPosting> embedAll(List<JobPosting> postings) {
        if (!embeddingClient.configured()) {
            return postings;
        }
        List<JobPosting> result = new ArrayList<>(postings);
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < postings.size() && missing.size() < MAX_EMBED_PER_SYNC; i++) {
            if (postings.get(i).embedding() == null) {
                missing.add(i);
            }
        }
        embedInBatches(missing.stream().map(postings::get).toList(), (position, vector) -> {
            int index = missing.get(position);
            result.set(index, postings.get(index).withEmbedding(vector, embeddingClient.model()));
            return true;
        });
        return result;
    }

    /**
     * Re-embeds stored postings whose vector is missing or made by another model, a page of at most
     * {@link #MAX_EMBED_PER_SYNC} at a time, within one embed budget. The next page is read only after a full
     * page was wholly re-embedded, so a failure or the end of the budget ends the pass.
     */
    private int reembedStale() {
        if (!embeddingClient.configured()) {
            return 0;
        }
        String model = embeddingClient.model();
        long startedNanos = nanoClock.getAsLong();
        int total = 0;
        while (true) {
            List<StalePosting> page = repository.findStale(model, MAX_EMBED_PER_SYNC);
            if (page.isEmpty()) {
                return total;
            }
            int done = embedInBatches(startedNanos, page.stream().map(StalePosting::posting).toList(),
                    (position, vector) -> repository.updateEmbedding(page.get(position).id(), vector, model) > 0);
            total += done;
            if (page.size() < MAX_EMBED_PER_SYNC || done < page.size()) {
                return total;
            }
        }
    }

    /** Where one embedded posting goes; answers whether it was stored. */
    @FunctionalInterface
    private interface EmbeddedSink {
        boolean accept(int position, float[] vector);
    }

    private int embedInBatches(List<JobPosting> postings, EmbeddedSink sink) {
        return embedInBatches(nanoClock.getAsLong(), postings, sink);
    }

    /**
     * Embeds the postings' documents in batches of the client's size, checking the budget that began at
     * {@code startedNanos} before each batch, and hands each vector to {@code sink}. Answers how many were stored;
     * a text that fails is skipped, as one embedding at a time was before batching.
     */
    private int embedInBatches(long startedNanos, List<JobPosting> postings, EmbeddedSink sink) {
        int batchSize = Math.max(1, embeddingClient.batchSize());
        long budgetNanos = embedBudget.toNanos();
        int stored = 0;
        for (int from = 0; from < postings.size(); from += batchSize) {
            if (nanoClock.getAsLong() - startedNanos >= budgetNanos) {
                break;
            }
            int to = Math.min(postings.size(), from + batchSize);
            List<String> texts = postings.subList(from, to).stream().map(CvRagRetriever::jobDocumentText).toList();
            List<Optional<float[]>> vectors = embeddingClient.embedAll(texts, CvRagRetriever.TASK_DOCUMENT);
            for (int i = 0; i < texts.size(); i++) {
                Optional<float[]> vector = i < vectors.size() ? vectors.get(i) : Optional.empty();
                if (vector.isPresent() && sink.accept(from + i, vector.get())) {
                    stored++;
                }
            }
        }
        return stored;
    }

    private boolean acquire(ReentrantLock lock) {
        try {
            return lock.tryLock(lockWait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
