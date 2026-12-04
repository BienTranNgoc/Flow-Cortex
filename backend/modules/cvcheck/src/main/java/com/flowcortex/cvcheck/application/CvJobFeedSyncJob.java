package com.flowcortex.cvcheck.application;

import com.flowcortex.cvcheck.infrastructure.CvJobPostingRepository;
import com.flowcortex.cvcheck.infrastructure.JobFeedClient;
import com.flowcortex.cvcheck.infrastructure.JobPosting;
import com.flowcortex.jobs.api.ClusterJob;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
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

    private final JobFeedClient feedClient;
    private final CvJobPostingRepository repository;
    private final Duration interval;
    /** Longest a caller waits for a stripe held by another role's fetch before it settles for what is stored. */
    private final Duration lockWait;
    /** A fixed set of locks shared by every role key, so a client-chosen role cannot grow the lock table. */
    private final ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];

    @Autowired
    CvJobFeedSyncJob(
            JobFeedClient feedClient,
            CvJobPostingRepository repository,
            @Value("${flowcortex.cvcheck.job-sync-interval:P7D}") Duration interval) {
        this(feedClient, repository, interval, JobFeedClient.FEED_BUDGET);
    }

    CvJobFeedSyncJob(JobFeedClient feedClient, CvJobPostingRepository repository, Duration interval,
            Duration lockWait) {
        this.feedClient = feedClient;
        this.repository = repository;
        this.interval = interval;
        this.lockWait = lockWait;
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

    /** Covers the worst case of every role waiting out the lock and then the whole feed budget, plus a minute. */
    @Override
    public Duration lease() {
        return lockWait.plus(JobFeedClient.FEED_BUDGET).multipliedBy(MAX_WEEKLY_ROLES).plusMinutes(1);
    }

    public Duration refreshWindow() {
        return interval;
    }

    public boolean providerConfigured() {
        return feedClient.configured();
    }

    /**
     * Refreshes the most recently used roles first, then prunes what the interval has outdated: the roles are read
     * before the prune, so a role whose rows are about to expire is fetched again rather than forgotten.
     */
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

    /** The role's postings synced within the interval, fetched from the providers only when there are none. */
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
                repository.upsertForRole(roleKey, fetched, now);
                LOG.info("cvcheck.job_feed_role_sync roleKey={} fetched={}", roleKey, fetched.size());
            }
            return fetched;
        } finally {
            lock.unlock();
        }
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
