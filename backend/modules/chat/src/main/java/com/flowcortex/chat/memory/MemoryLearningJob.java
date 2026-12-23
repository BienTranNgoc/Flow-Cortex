package com.flowcortex.chat.memory;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryDue.Claimed;
import com.flowcortex.chat.memory.MemoryFactStore.Applied;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.chat.memory.PassOutcome.Action;
import com.flowcortex.chat.memory.VerdictParser.Parsed;
import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Learns facts from the conversations that came due. The cluster runner calls {@link #run()} on one instance at a
 * time; it only claims the free worker slots' worth of rows and hands each to the job's own pool, so it returns
 * at once and never waits for a model. A pass reads the messages after the conversation's cursor, makes one
 * model call, and commits its fact writes and the cursor move in one transaction that takes the member lock
 * first; a pass whose conversation is gone or whose cursor moved writes nothing.
 */
@Component("chatMemoryLearningJob")
public class MemoryLearningJob implements ClusterJob {

    static final String PASSES = "chat.memory.passes";

    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Applied NOTHING = new Applied(0, 0, 0, 0);
    private static final Logger LOG = LoggerFactory.getLogger(MemoryLearningJob.class);

    private final MemoryDue due;
    private final MemoryFactStore facts;
    private final ChatMemorySwitch memorySwitch;
    private final ChatMemoryProperties properties;
    private final LlmSlots llm;
    private final TransactionTemplate transactions;
    private final MeterRegistry meters;
    private final Clock clock;
    private final ThreadPoolExecutor executor;
    private final AtomicLong finished = new AtomicLong();

    MemoryLearningJob(MemoryDue due, MemoryFactStore facts, ChatMemorySwitch memorySwitch,
            ChatMemoryProperties properties, LlmSlots llm, PlatformTransactionManager transactionManager,
            MeterRegistry meters, Clock clock) {
        this.due = due;
        this.facts = facts;
        this.memorySwitch = memorySwitch;
        this.properties = properties;
        this.llm = llm;
        this.transactions = new TransactionTemplate(transactionManager);
        this.meters = meters;
        this.clock = clock;
        AtomicInteger threadNumber = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(properties.workers(), properties.workers(), 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(properties.workers()), task -> {
                    Thread thread = new Thread(task, "chat-memory-" + threadNumber.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    @Override
    public String name() {
        return "chat.memory-learning";
    }

    @Override
    public Duration interval() {
        return properties.poll();
    }

    /** Covers only {@link #run()}, which hands rows to the pool and returns; each row has its own lease. */
    @Override
    public Duration lease() {
        return LEASE;
    }

    @Override
    public void run() {
        try {
            runDue(clock.instant());
        } catch (RuntimeException e) {
            LOG.warn("chat.memory run outcome=error type={}", e.getClass().getSimpleName());
        }
    }

    /**
     * Claims the conversations due at {@code now} that the pool has room for and queues a pass for each; returns
     * how many it claimed. Nothing happens while remembering is off.
     */
    public int runDue(Instant now) {
        if (!memorySwitch.enabled()) {
            return 0;
        }
        int free = properties.workers() - executor.getActiveCount() - executor.getQueue().size();
        if (free <= 0) {
            return 0;
        }
        List<Claimed> claimed = due.claim(now, free);
        for (Claimed row : claimed) {
            try {
                executor.execute(() -> pass(row, now));
            } catch (RejectedExecutionException e) {
                LOG.warn("chat.memory pass outcome=rejected workers={}", properties.workers());
                due.releaseLease(row.id());
            }
        }
        return claimed.size();
    }

    /** Passes this instance has finished, whatever their outcome; lets a test wait for the ones it started. */
    public long finished() {
        return finished.get();
    }

    private void pass(Claimed row, Instant now) {
        try {
            learn(row, now);
        } catch (RuntimeException e) {
            // The lease runs out and the next claim retries; the exception text can hold row values.
            LOG.warn("chat.memory pass outcome=error type={}", e.getClass().getSimpleName());
            meters.counter(PASSES, "outcome", "error").increment();
        } finally {
            finished.incrementAndGet();
        }
    }

    private void learn(Claimed row, Instant now) {
        List<PassBatch.Row> rows = due.rowsAfter(row.id(), row.throughSeq());
        // Read after the rows, so an edit missing here is later than every one of them.
        PassBatch batch = PassBatch.from(rows, row.throughSeq(), facts.lastEdits(row.ownerId()).values());
        LlmJsonResult result = null;
        Parsed parsed = null;
        List<Fact> known = List.of();
        if (!batch.sent().isEmpty()) {
            known = facts.all(row.ownerId());
            result = ask(known, batch);
            if (result == null) {
                return;
            }
            if (result instanceof LlmJsonResult.Answered answered) {
                parsed = VerdictParser.parse(answered.json());
            }
        }
        Integer cursor = due.cursorOf(row.id());
        PassOutcome outcome = PassOutcome.decide(batch, result, parsed, cursor != null && cursor == row.throughSeq(),
                cursor != null);
        Applied applied = NOTHING;
        String label = outcome.label();
        if (outcome.action() == Action.KEEP_CURSOR) {
            due.clear(row.id(), row.throughSeq());
        } else if (outcome.action() == Action.ADVANCE || outcome.action() == Action.APPLY) {
            applied = commit(row, outcome, batch, parsed, known, now);
            if (applied == null) {
                applied = NOTHING;
                label = "discarded";
            }
        }
        report(label, applied, result);
    }

    /** The model's answer; a refused request reads as a failure, and null means the worker was interrupted. */
    private LlmJsonResult ask(List<Fact> known, PassBatch batch) {
        String userText = LearningPrompt.userText(known, batch);
        try {
            return llm.generateJson(new LlmSlotRequest(MemorySlot.NAME, LearningPrompt.SYSTEM, userText,
                    LearningPrompt.SCHEMA, 0.0));
        } catch (IllegalArgumentException e) {
            return new LlmJsonResult.Failed(LlmJsonResult.Kind.REJECTED);
        } catch (IllegalStateException e) {
            LOG.info("chat.memory pass outcome=interrupted");
            meters.counter(PASSES, "outcome", "interrupted").increment();
            return null;
        }
    }

    /** Member lock first, then the cursor move; null when the cursor moved or the conversation went. */
    private Applied commit(Claimed row, PassOutcome outcome, PassBatch batch, Parsed parsed, List<Fact> known,
            Instant now) {
        return transactions.execute(status -> {
            facts.lockMember(row.ownerId());
            if (due.finish(row.id(), row.throughSeq(), outcome.throughSeq(), outcome.dueNow(), now) == 0) {
                status.setRollbackOnly();
                return null;
            }
            if (outcome.action() == Action.APPLY) {
                return facts.apply(row.ownerId(), parsed.verdicts(), known, batch.oldest(), properties.maxFacts());
            }
            return NOTHING;
        });
    }

    private void report(String label, Applied applied, LlmJsonResult result) {
        int in = result instanceof LlmJsonResult.Answered answered ? answered.inputTokens() : 0;
        int out = result instanceof LlmJsonResult.Answered answered ? answered.outputTokens() : 0;
        meters.counter(PASSES, "outcome", label).increment();
        LOG.info("chat.memory pass outcome={} added={} updated={} deleted={} dropped_at_cap={} input_tokens={} "
                + "output_tokens={}", label, applied.added(), applied.updated(), applied.deleted(),
                applied.droppedAtCap(), in, out);
    }
}
