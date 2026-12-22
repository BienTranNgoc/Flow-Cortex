package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryDue.Claimed;
import com.flowcortex.chat.memory.MemoryFactStore.Applied;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.chat.memory.PassBatch.Row;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class MemoryLearningJobTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    private final MemoryDue due = mock(MemoryDue.class);
    private final MemoryFactStore facts = mock(MemoryFactStore.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private final LlmSlots llm = mock(LlmSlots.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private MemoryLearningJob job;

    private MemoryLearningJob job(int workers) {
        when(txManager.getTransaction(any())).thenAnswer(inv -> new SimpleTransactionStatus());
        ChatMemoryProperties properties = new ChatMemoryProperties(true, Duration.ofMinutes(5),
                Duration.ofMinutes(5), Duration.ofSeconds(30), workers, 100, 50);
        job = new MemoryLearningJob(due, facts, memorySwitch, properties, llm,
                txManager, meters, Clock.fixed(NOW, ZoneOffset.UTC));
        return job;
    }

    private void awaitFinished(long expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (job.finished() < expected && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(job.finished()).isGreaterThanOrEqualTo(expected);
    }

    @AfterEach
    void stopThePool() {
        if (job != null) {
            job.shutdown();
        }
    }

    @Test
    void theLeaseCheckRefusesALeaseUnderTwiceTheSlotsWorstCase() throws Exception {
        assertThatThrownBy(() -> MemorySlot.check(Duration.ofSeconds(179), Duration.ofSeconds(90)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("chat-memory");
        assertThatThrownBy(() -> MemorySlot.check(Duration.ofMinutes(2), Duration.ofMinutes(2)))
                .isInstanceOf(IllegalStateException.class);

        ChatMemoryProperties props = new ChatMemoryProperties(true, Duration.ofMinutes(5),
                Duration.ofMinutes(5), Duration.ofSeconds(30), 2, 100, 50);
        when(llm.jsonWorstCase(MemorySlot.NAME)).thenReturn(Duration.ofSeconds(60));
        InitializingBean check = new MemorySlot.Check().chatMemorySlotFits(llm, props);
        check.afterPropertiesSet();
    }

    @Test
    void theLeaseCheckPassesAtTheDefaultsAndAtExactlyTwiceTheWorstCase() {
        assertThatCode(() -> MemorySlot.check(Duration.ofMinutes(5), Duration.ofSeconds(90))).doesNotThrowAnyException();
        assertThatCode(() -> MemorySlot.check(Duration.ofSeconds(180), Duration.ofSeconds(90))).doesNotThrowAnyException();
    }

    @Test
    void clusterJobMetadataMatchesProperties() {
        MemoryLearningJob j = job(2);
        assertThat(j.name()).isEqualTo("chat.memory-learning");
        assertThat(j.interval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(j.lease()).isEqualTo(Duration.ofMinutes(2));
    }

    @Test
    void withRememberingOffNothingIsClaimed() {
        when(memorySwitch.enabled()).thenReturn(false);

        assertThat(job(2).runDue(NOW)).isZero();

        verify(due, never()).claim(any(), anyInt());
    }

    @Test
    void runNeverThrowsEvenWhenTheClaimFails() {
        when(memorySwitch.enabled()).thenReturn(true);
        when(due.claim(any(), anyInt())).thenThrow(new IllegalStateException("database down"));

        assertThatCode(() -> job(2).run()).doesNotThrowAnyException();
    }

    @Test
    void aClaimedRowThePoolCannotTakeIsReleasedSoTheNextPollTakesItAgain() throws InterruptedException {
        when(memorySwitch.enabled()).thenReturn(true);
        CountDownLatch gate = new CountDownLatch(1);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID rejected = UUID.randomUUID();
        when(due.claim(any(), anyInt())).thenReturn(List.of(new Claimed(first, UUID.randomUUID(), 0),
                new Claimed(second, UUID.randomUUID(), 0), new Claimed(rejected, UUID.randomUUID(), 0)));
        when(due.rowsAfter(any(), anyInt())).thenAnswer(call -> {
            gate.await(10, TimeUnit.SECONDS);
            return List.of();
        });

        MemoryLearningJob j = job(1);
        j.runDue(NOW);
        verify(due, timeout(2000)).releaseLease(rejected);
        assertThat(j.runDue(NOW)).isZero();
        gate.countDown();
        awaitFinished(2);

        verify(due, never()).releaseLease(first);
        verify(due, never()).releaseLease(second);
    }

    @Test
    void learnAppliesVerdictsClearsEmptyBatchesAndHandlesDiscardedAndFailures() throws Exception {
        when(memorySwitch.enabled()).thenReturn(true);
        UUID owner = UUID.randomUUID();
        UUID cApply = UUID.randomUUID();
        UUID cEmpty = UUID.randomUUID();
        UUID cDiscarded = UUID.randomUUID();
        UUID cRejected = UUID.randomUUID();
        UUID cInterrupted = UUID.randomUUID();
        UUID cError = UUID.randomUUID();
        UUID cMissing = UUID.randomUUID();

        List<Row> rows = List.of(
                new Row(1, "user", "text", "done", "My brand is Acme", false, NOW.minusSeconds(9)),
                new Row(2, "assistant", "text", "done", "Got it", false, NOW.minusSeconds(8)));
        List<Fact> known = List.of(new Fact(UUID.randomUUID(), "tone", "Tone", "Casual", NOW));
        when(facts.all(owner)).thenReturn(known);

        when(due.rowsAfter(cApply, 0)).thenReturn(rows);
        when(due.cursorOf(cApply)).thenReturn(0);
        when(due.finish(eq(cApply), eq(0), eq(2), eq(false), eq(NOW))).thenReturn(1);
        when(facts.apply(eq(owner), any(), any(), any(), eq(100))).thenReturn(new Applied(1, 0, 0, 0));

        when(due.rowsAfter(cEmpty, 0)).thenReturn(List.of());
        when(due.cursorOf(cEmpty)).thenReturn(0);
        when(due.finish(eq(cEmpty), eq(0), eq(0), eq(false), eq(NOW))).thenReturn(1);

        when(due.rowsAfter(cDiscarded, 0)).thenReturn(rows);
        when(due.cursorOf(cDiscarded)).thenReturn(0);
        when(due.finish(eq(cDiscarded), eq(0), eq(2), anyBoolean(), eq(NOW))).thenReturn(0);

        when(due.rowsAfter(cRejected, 0)).thenReturn(rows);
        when(due.cursorOf(cRejected)).thenReturn(0);
        when(due.finish(eq(cRejected), eq(0), eq(2), anyBoolean(), eq(NOW))).thenReturn(1);

        when(due.rowsAfter(cInterrupted, 0)).thenReturn(rows);
        when(due.rowsAfter(cError, 0)).thenThrow(new RuntimeException("boom"));
        when(due.rowsAfter(cMissing, 0)).thenReturn(rows);
        when(due.cursorOf(cMissing)).thenReturn(null);

        String validJson = "{\"ops\":[{\"op\":\"add\",\"factKey\":\"brand\",\"label\":\"Brand\",\"value\":\"Acme\"}]}";
        when(llm.generateJson(any(LlmSlotRequest.class)))
                .thenReturn(new LlmJsonResult.Answered(validJson, "m", 10, 5))
                .thenReturn(new LlmJsonResult.Answered(validJson, "m", 10, 5))
                .thenThrow(new IllegalArgumentException("bad prompt"))
                .thenThrow(new IllegalStateException("interrupted"))
                .thenReturn(new LlmJsonResult.Answered(validJson, "m", 10, 5));

        when(due.claim(eq(NOW), anyInt()))
                .thenReturn(List.of(new Claimed(cApply, owner, 0)))
                .thenReturn(List.of(new Claimed(cEmpty, owner, 0)))
                .thenReturn(List.of(new Claimed(cDiscarded, owner, 0)))
                .thenReturn(List.of(new Claimed(cRejected, owner, 0)))
                .thenReturn(List.of(new Claimed(cInterrupted, owner, 0)))
                .thenReturn(List.of(new Claimed(cError, owner, 0)))
                .thenReturn(List.of(new Claimed(cMissing, owner, 0)));

        MemoryLearningJob j = job(1);
        for (int i = 1; i <= 7; i++) {
            j.run();
            awaitFinished(i);
        }

        verify(facts).apply(eq(owner), any(), eq(known), eq(NOW.minusSeconds(9)), eq(100));
        verify(due).clear(cRejected, 0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "applied").count()).isEqualTo(1.0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "advanced").count()).isEqualTo(1.0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "failed").count()).isEqualTo(1.0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "discarded").count()).isEqualTo(2.0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "interrupted").count()).isEqualTo(1.0);
        assertThat(meters.counter(MemoryLearningJob.PASSES, "outcome", "error").count()).isEqualTo(1.0);
    }

    @Test
    void learningPromptFormatsEmptyAndPopulatedFacts() {
        PassBatch batch = PassBatch.from(List.of(
                new Row(1, "user", "text", "done", "Hi", false, NOW),
                new Row(2, "assistant", "text", "done", "Hello", false, NOW)), 0, List.of());

        String withoutFacts = LearningPrompt.userText(List.of(), batch);
        assertThat(withoutFacts).contains("(none)").contains("<<<MESSAGE>>>");

        String withFacts = LearningPrompt.userText(
                List.of(new Fact(UUID.randomUUID(), "brand", "Brand", "Acme", NOW)), batch);
        assertThat(withFacts).contains("- [brand] Brand: \"Acme\"");
    }
}
