package com.flowcortex.chat.turn;

import com.flowcortex.chat.cards.Attachments;
import com.flowcortex.chat.config.ChatProperties;
import com.flowcortex.chat.memory.MemoryDue;
import com.flowcortex.chat.personal.MemberContext;
import com.flowcortex.chat.quota.ChatQuota;
import com.flowcortex.chat.tools.ChatSurface;
import com.flowcortex.chat.tools.ChatTools;
import com.flowcortex.chat.tools.SurfaceProfiles;
import com.flowcortex.chat.tools.ToolContext;
import com.flowcortex.chat.tools.ToolDecider;
import com.flowcortex.chat.tools.ToolRounds;
import com.flowcortex.llm.api.AnswerText;
import com.flowcortex.llm.api.LlmChatListener;
import com.flowcortex.llm.api.LlmChatOutcome;
import com.flowcortex.llm.api.LlmChatRequest;
import com.flowcortex.llm.api.LlmChats;
import io.micrometer.context.ContextSnapshotFactory;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs turns on a bounded pool ({@code turn-threads}, a queue of {@code turn-queue}). The answer streams to
 * {@link ChatEvents} and is checkpointed to its row; the one terminal write is conditional on the row still
 * streaming, and only the writer that wins it refunds a failure and announces the end. A turn whose row is
 * gone (conversation deleted) or already ended by the sweeper just stops, quietly.
 */
@Component("chatTurnRunner")
public class TurnRunner {

    static final int CHECKPOINT_CHARS = 400;
    static final long CHECKPOINT_NANOS = TimeUnit.SECONDS.toNanos(1);
    static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(500);

    private static final Logger LOG = LoggerFactory.getLogger(TurnRunner.class);
    private static final ChatSurface SURFACE = ChatSurface.MEMBER_CHAT;
    private static final String WRITING_SCRIPT = "{\"activity\":\"video_script\"}";

    private final TurnStore store;
    private final ChatEvents events;
    private final LlmChats chats;
    private final ChatQuota quota;
    private final ChatTelemetry telemetry;
    private final TurnUsageLedger usageLedger;
    private final ChatProperties properties;
    private final Clock clock;
    private final ChatTools tools;
    private final SurfaceProfiles profiles;
    private final ToolDecider decider;
    private final JsonMapper jsonMapper;
    private final MemberContext memberContext;
    private final MemoryDue memoryDue;
    private final MessageSource messages;
    private final ThreadPoolExecutor executor;
    private final ContextSnapshotFactory snapshots = ContextSnapshotFactory.builder().build();

    TurnRunner(TurnStore store, ChatEvents events, LlmChats chats, ChatQuota quota, ChatTelemetry telemetry,
            TurnUsageLedger usageLedger, ChatProperties properties, Clock clock, ChatTools tools,
            SurfaceProfiles profiles, ToolDecider decider, JsonMapper jsonMapper, MemberContext memberContext,
            MemoryDue memoryDue, MessageSource messages) {
        this.tools = tools;
        this.profiles = profiles;
        this.decider = decider;
        this.jsonMapper = jsonMapper;
        this.memberContext = memberContext;
        this.memoryDue = memoryDue;
        this.messages = messages;
        this.store = store;
        this.events = events;
        this.chats = chats;
        this.quota = quota;
        this.telemetry = telemetry;
        this.usageLedger = usageLedger;
        this.properties = properties;
        this.clock = clock;
        AtomicInteger threadNumber = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(properties.turnThreads(), properties.turnThreads(), 0L,
                TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(properties.turnQueue()), task -> {
                    Thread thread = new Thread(task, "chat-turn-" + threadNumber.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** True when no turn is running or waiting on this instance. */
    public boolean idle() {
        return executor.getActiveCount() == 0 && executor.getQueue().isEmpty();
    }

    /** Queues the turn; a full pool fails it at once, so the conversation is never left locked. */
    public void start(TurnJob job) {
        Runnable task = snapshots.captureAll().wrap(() -> run(job));
        try {
            executor.execute(task);
        } catch (RejectedExecutionException e) {
            LOG.warn("chat.turn outcome=rejected threads={} queue={}", properties.turnThreads(),
                    properties.turnQueue());
            conclude(job, "failed", "", "busy", System.nanoTime(), new TurnUsage(chats.open()));
        }
    }

    private void run(TurnJob job) {
        long started = System.nanoTime();
        TurnListener listener = new TurnListener(job);
        TurnUsage usage = new TurnUsage(chats.open());
        try {
            if (store.stopRequested(job.assistantId()).isEmpty()) {
                telemetry.turn("gone", "before_start", 0, 0, started);
                return;
            }
            List<TurnStore.Turn> window = store.window(job.conversationId(), job.userSeq(), ChatPromptBuilder.WINDOW);
            LlmChatRequest request = ChatPromptBuilder.request(properties.model(), window, job.language(),
                    memberBlock(job), profiles.declarations(SURFACE), properties.maxOutputTokens(),
                    properties.thinkingBudget());
            ToolContext context = new ToolContext(job.ownerId(), job.conversationId(), Attachments.fromPayload(
                    jsonMapper, store.latestAttachments(job.conversationId(), job.userSeq(),
                            ChatPromptBuilder.WINDOW)),
                    window.stream().filter(turn -> "user".equals(turn.role()) && "text".equals(turn.kind())
                            && turn.body() != null && !turn.body().isBlank()).map(TurnStore.Turn::body).toList(),
                    listener);
            int maxRounds = Math.min(profiles.profile(SURFACE).maxRounds(), properties.maxToolRounds());
            ToolRounds.Result result = ToolRounds.run(usage, request, tools, decider, SURFACE, context, listener,
                    maxRounds, listener::startNewRound);
            if (result.limitReached()) {
                LOG.warn("chat.turn outcome=tool_rounds_exhausted rounds={}", maxRounds);
            }
            if (result.failure() != null) {
                conclude(job, "failed", listener.sanitized(), result.failure(), started, usage);
                return;
            }
            if (result.cardProposed() && listener.sanitized().isBlank()
                    && (result.outcome() instanceof LlmChatOutcome.Finished
                            || result.outcome() instanceof LlmChatOutcome.Truncated)) {
                cardFallback(job, listener.writingScript).ifPresent(listener::onText);
            }
            end(job, listener, result.outcome(), result.cardProposed(), started, usage);
        } catch (RuntimeException e) {
            LOG.error("chat.turn outcome=error", e);
            conclude(job, "failed", listener.sanitized(), "internal", started, usage);
        }
    }

    /** The line that invites the member to review the card, in their language; empty when the bundle has none. */
    private Optional<String> cardFallback(TurnJob job, boolean script) {
        Locale locale = Locale.forLanguageTag(job.language() == null ? "en" : job.language());
        String line = script ? messages.getMessage("chat.turn.scriptFallback", null, null, locale)
                : messages.getMessage("chat.turn.cardFallback", null, null, locale);
        return line == null || line.isBlank() ? Optional.empty() : Optional.of(line);
    }

    private void end(TurnJob job, TurnListener listener, LlmChatOutcome outcome, boolean cardProposed,
            long started, TurnUsage usage) {
        String body = listener.sanitized();
        switch (outcome) {
            case LlmChatOutcome.Finished _ -> {
                if (body.isBlank() && !cardProposed) {
                    conclude(job, "failed", body, "empty", started, usage);
                } else {
                    conclude(job, "done", body, null, started, usage);
                }
            }
            case LlmChatOutcome.Truncated truncated -> {
                if (body.isBlank() && !cardProposed) {
                    conclude(job, "failed", body, "empty", started, usage);
                } else {
                    LOG.info("chat.turn outcome=truncated output_tokens={}", truncated.outputTokens());
                    conclude(job, "done", body, null, started, usage);
                }
            }
            case LlmChatOutcome.Cancelled _ -> {
                switch (listener.endedBy()) {
                    case GONE -> {
                        telemetry.turn("gone", "row_ended", 0, 0, started);
                        usageLedger.record(job, TurnUsageLedger.DISCARDED, null, usage);
                    }
                    case TIMEOUT -> conclude(job, "failed", body, "timeout", started, usage);
                    default -> conclude(job, "stopped", body, null, started, usage);
                }
            }
            case LlmChatOutcome.Blocked _ -> conclude(job, "failed", body, "blocked", started, usage);
            case LlmChatOutcome.Failed failed ->
                    conclude(job, "failed", body, failed.kind().name().toLowerCase(Locale.ROOT), started, usage);
        }
    }

    /**
     * The conditional terminal write, then (for the winner only) the refund of a failure and the event. The usage
     * is recorded last and whoever won, since the tokens were spent either way.
     */
    private void conclude(TurnJob job, String status, String body, String errorCode, long started,
            TurnUsage usage) {
        String payload = errorCode == null ? null : "{\"error\":\"" + errorCode + "\"}";
        if (store.finish(job.assistantId(), status, body, payload) != 1) {
            telemetry.turn("superseded", status, 0, 0, started);
            usageLedger.record(job, TurnUsageLedger.DISCARDED, null, usage);
            return;
        }
        try {
            if ("failed".equals(status)) {
                refund(job);
            }
            events.updated(job.conversationId(), job.assistantId());
            telemetry.turn(status, errorCode == null ? "none" : errorCode, usage.inputTokens(),
                    usage.outputTokens(), started);
            turnEnded(job, status);
        } finally {
            usageLedger.record(job, status, errorCode, usage);
        }
    }

    /** Only the winner of the terminal write gets here; the schedule of what the chat learns never fails the turn. */
    private void turnEnded(TurnJob job, String status) {
        try {
            memoryDue.turnEnded(job.conversationId(), status, clock.instant());
        } catch (RuntimeException e) {
            LOG.error("chat.memory outcome=turn_ended_failed", e);
        }
    }

    /** The member block of the instruction; empty when it cannot be built, so the turn runs without it. */
    private String memberBlock(TurnJob job) {
        try {
            String block = memberContext.block(job.ownerId(), job.conversationId());
            return block == null ? "" : block;
        } catch (RuntimeException e) {
            LOG.warn("chat.personal part=block outcome=read_failed error={}", e.getClass().getSimpleName());
            return "";
        }
    }

    private void refund(TurnJob job) {
        if (job.chargeDay() == null) {
            return;
        }
        try {
            quota.refund(job.ownerId(), job.chargeDay());
        } catch (RuntimeException e) {
            LOG.error("chat.turn outcome=refund_failed", e);
        }
    }

    enum EndedBy { NONE, GONE, STOP, TIMEOUT }

    /**
     * One streamed round. {@link #cancelled()} is polled from a watcher thread as well as the calling one:
     * it reads the row at most every 500 ms and caches the verdict, and the first reason found is kept.
     */
    private final class TurnListener implements LlmChatListener, ToolContext.ScriptTurn {

        private final TurnJob job;
        private final StringBuilder buffer = new StringBuilder();
        private final AtomicReference<EndedBy> ended = new AtomicReference<>(EndedBy.NONE);
        private final AtomicLong lastPoll = new AtomicLong(System.nanoTime() - POLL_NANOS);
        private volatile boolean pendingBreak;
        /** The turn's card, if any, is a video script. */
        private boolean writingScript;
        private int checkpointedLength;
        private long lastCheckpoint = System.nanoTime();

        TurnListener(TurnJob job) {
            this.job = job;
        }

        /** The next piece of text starts a new paragraph: it follows a round of tool calls. */
        void startNewRound() {
            pendingBreak = true;
        }

        @Override
        public void onText(String chunk) {
            if (pendingBreak && !buffer.isEmpty()) {
                chunk = "\n\n" + chunk;
            }
            pendingBreak = false;
            int offset = buffer.length();
            buffer.append(chunk);
            try {
                events.delta(job.conversationId(), job.assistantId(), offset, chunk);
            } catch (RuntimeException e) {
                LOG.warn("chat.delta outcome=publish_failed", e);
            }
            checkpoint();
        }

        @Override
        public void onToolCall(String name, String argsJson, String providerState) {
            // The calls arrive again on the round's Finished outcome, which is where they run.
        }

        @Override
        public boolean cancelled() {
            if (ended.get() != EndedBy.NONE) {
                return true;
            }
            long now = System.nanoTime();
            long last = lastPoll.get();
            if (now - last >= POLL_NANOS && lastPoll.compareAndSet(last, now)) {
                poll();
            }
            if (ended.get() == EndedBy.NONE && clock.instant().isAfter(job.deadline())) {
                ended.compareAndSet(EndedBy.NONE, EndedBy.TIMEOUT);
            }
            return ended.get() != EndedBy.NONE;
        }

        @Override
        public UUID answerId() {
            return job.assistantId();
        }

        @Override
        public boolean stopped() {
            return cancelled();
        }

        @Override
        public boolean stoppedNow() {
            lastPoll.set(System.nanoTime());
            if (ended.get() == EndedBy.NONE) {
                poll();
            }
            return cancelled();
        }

        @Override
        public void writing(boolean active) {
            writingScript = active;
            try {
                // The thread reloads the row, so the text streamed so far has to be in it.
                if (!buffer.isEmpty()) {
                    store.checkpoint(job.assistantId(), sanitized());
                }
                if (store.activity(job.assistantId(), active ? WRITING_SCRIPT : null) == 1) {
                    events.updated(job.conversationId(), job.assistantId());
                }
            } catch (RuntimeException e) {
                LOG.warn("chat.turn outcome=activity_failed", e);
            }
        }

        EndedBy endedBy() {
            EndedBy reason = ended.get();
            return reason == EndedBy.NONE ? EndedBy.STOP : reason;
        }

        String sanitized() {
            return AnswerText.withoutLinks(buffer.toString());
        }

        private void poll() {
            try {
                Optional<Boolean> stop = store.stopRequested(job.assistantId());
                if (stop.isEmpty()) {
                    ended.compareAndSet(EndedBy.NONE, EndedBy.GONE);
                } else if (stop.get()) {
                    ended.compareAndSet(EndedBy.NONE, EndedBy.STOP);
                }
            } catch (RuntimeException e) {
                LOG.warn("chat.turn outcome=poll_failed", e);
            }
        }

        private void checkpoint() {
            int unsaved = buffer.length() - checkpointedLength;
            long now = System.nanoTime();
            if (unsaved < CHECKPOINT_CHARS && now - lastCheckpoint < CHECKPOINT_NANOS) {
                return;
            }
            lastCheckpoint = now;
            checkpointedLength = buffer.length();
            try {
                if (store.checkpoint(job.assistantId(), sanitized()) == 0) {
                    ended.compareAndSet(EndedBy.NONE, EndedBy.GONE);
                }
            } catch (RuntimeException e) {
                LOG.warn("chat.turn outcome=checkpoint_failed", e);
            }
        }
    }
}
