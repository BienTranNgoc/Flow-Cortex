package com.flowcortex.chat.script;

import com.flowcortex.chat.cards.Attachment;
import com.flowcortex.chat.cards.ScriptCard;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import io.micrometer.context.ContextSnapshotFactory;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Writes one video script with at most two model calls, the second to repair a broken answer, inside one time
 * budget. The calling thread waits and interrupts the call once the turn is stopped.
 */
@Component("chatVideoScriptWriter")
public class VideoScriptWriter {

    static final String SLOT = "chat-script";
    static final Duration BUDGET = Duration.ofSeconds(120);
    private static final Duration POLL = Duration.ofMillis(500);
    private static final double TEMPERATURE = 0.7;
    private static final int MAX_CALLS = 2;
    private static final Logger LOG = LoggerFactory.getLogger(VideoScriptWriter.class);

    private final LlmSlots llm;
    private final Duration budget;
    private final Duration poll;
    private final ContextSnapshotFactory snapshots = ContextSnapshotFactory.builder().build();

    @Autowired
    public VideoScriptWriter(LlmSlots llm) {
        this(llm, BUDGET, POLL);
    }

    VideoScriptWriter(LlmSlots llm, Duration budget, Duration poll) {
        this.llm = llm;
        this.budget = budget;
        this.poll = poll;
    }

    /** {@code current} is the script to change, or null for a new one. */
    public record Input(List<String> memberTexts, String request, List<Attachment> photos, ScriptCard current) {
    }

    public sealed interface Outcome {

        record Written(VideoScript script) implements Outcome {
        }

        record TopicMissing() implements Outcome {
        }

        record Failed() implements Outcome {
        }

        record Stopped() implements Outcome {
        }
    }

    public Outcome write(Input input, BooleanSupplier stopped) {
        long deadline = System.nanoTime() + budget.toNanos();
        String asked = ScriptPrompt.userText(input.memberTexts(), input.request(), input.photos(), input.current());
        String userText = asked;
        for (int call = 1; call <= MAX_CALLS; call++) {
            if (stopped.getAsBoolean()) {
                return new Outcome.Stopped();
            }
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            LlmJsonResult result = ask(userText, left, stopped);
            if (result == null) {
                return new Outcome.Stopped();
            }
            if (!(result instanceof LlmJsonResult.Answered answered)) {
                LOG.info("chat.script call={} outcome={}", call, result instanceof LlmJsonResult.Failed failed
                        ? failed.kind() : "BLOCKED");
                break;
            }
            ScriptAnswer answer = ScriptAnswer.read(answered.json(), input.photos().size(), input.memberTexts());
            LOG.info("chat.script call={} outcome={} input_tokens={} output_tokens={}", call,
                    answer.topicMissing() ? "topic_missing" : answer.problems().isEmpty() ? "written" : "invalid",
                    answered.inputTokens(), answered.outputTokens());
            if (answer.topicMissing()) {
                return new Outcome.TopicMissing();
            }
            if (answer.problems().isEmpty()) {
                return new Outcome.Written(answer.script());
            }
            userText = asked + "\n\nYour previous answer could not be used: " + String.join("; ", answer.problems())
                    + ". Answer again with the whole corrected script.";
        }
        return new Outcome.Failed();
    }

    /** The model's answer, on a thread of its own; null when the turn was stopped while it was out. */
    private LlmJsonResult ask(String userText, long leftNanos, BooleanSupplier stopped) {
        LlmSlotRequest request = new LlmSlotRequest(SLOT, ScriptPrompt.SYSTEM, userText, ScriptPrompt.SCHEMA,
                TEMPERATURE, Duration.ofNanos(leftNanos), null);
        FutureTask<LlmJsonResult> task = new FutureTask<>(() -> llm.generateJson(request));
        Thread worker = Thread.ofVirtual().name("chat-script").start(snapshots.captureAll().wrap(task));
        long deadline = System.nanoTime() + leftNanos;
        try {
            while (true) {
                try {
                    return task.get(Math.max(1, Math.min(poll.toNanos(), deadline - System.nanoTime())),
                            TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    if (stopped.getAsBoolean()) {
                        worker.interrupt();
                        return null;
                    }
                    if (System.nanoTime() >= deadline) {
                        worker.interrupt();
                        return new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT);
                    }
                }
            }
        } catch (InterruptedException e) {
            worker.interrupt();
            Thread.currentThread().interrupt();
            return new LlmJsonResult.Failed(LlmJsonResult.Kind.TIMEOUT);
        } catch (ExecutionException e) {
            LOG.warn("chat.script outcome=error", e.getCause());
            return new LlmJsonResult.Failed(LlmJsonResult.Kind.REJECTED);
        }
    }
}
