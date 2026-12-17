package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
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
            @Value("${flowcortex.cvcheck.job-sync-interval:P7D}") Duration interval) {
        this(feedClient, repository, embeddingClient, interval, JobFeedClient.FEED_BUDGET);
    }

    CvJobFeedSyncJob(JobFeedClient feedClient, CvJobPostingRepository repository, Duration interval) {
        this(feedClient, repository, NOOP_EMBEDDING, interval, JobFeedClient.FEED_BUDGET);
    }

    CvJobFeedSyncJob(JobFeedClient feedClient, CvJobPostingRepository repository, Duration interval,
            Duration lockWait) {
        this(feedClient, repository, NOOP_EMBEDDING, interval, lockWait);
    }

    CvJobFeedSyncJob(
            JobFeedClient feedClient,
            CvJobPostingRepository repository,
            LlmEmbeddingClient embeddingClient,
            Duration interval,
            Duration lockWait) {
        this(feedClient, repository, embeddingClient, interval, lockWait, EMBED_BUDGET, System::nanoTime);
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

    @Override
    public Duration lease() {
        return lockWait.plus(JobFeedClient.FEED_BUDGET).plus(embedBudget)
                .multipliedBy(MAX_WEEKLY_ROLES).plusMinutes(1);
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
        LOG.info("cvcheck.job_feed_sync configured={} roles={} refreshed={} pruned={}", configured, roles.size(), total,
                pruned);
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

    private List<JobPosting> embedAll(List<JobPosting> postings) {
        if (!embeddingClient.configured()) {
            return postings;
        }
        long startedNanos = nanoClock.getAsLong();
        long budgetNanos = embedBudget.toNanos();
        int embeddedCount = 0;
        List<JobPosting> result = new ArrayList<>(postings.size());
        for (JobPosting job : postings) {
            if (job.embedding() != null
                    || embeddedCount >= MAX_EMBED_PER_SYNC
                    || nanoClock.getAsLong() - startedNanos >= budgetNanos) {
                result.add(job);
                continue;
            }
            embeddedCount++;
            Optional<float[]> vec = embeddingClient.embed(
                    CvRagRetriever.jobDocumentText(job), CvRagRetriever.TASK_DOCUMENT);
            result.add(vec.map(job::withEmbedding).orElse(job));
        }
        return result;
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
