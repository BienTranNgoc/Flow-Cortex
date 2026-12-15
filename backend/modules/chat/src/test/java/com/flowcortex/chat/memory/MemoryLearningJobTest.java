package com.flowcortex.chat.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryDue.Claimed;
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
import org.springframework.transaction.PlatformTransactionManager;

class MemoryLearningJobTest {

    private static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");

    private final MemoryDue due = mock(MemoryDue.class);
    private final ChatMemorySwitch memorySwitch = mock(ChatMemorySwitch.class);
    private MemoryLearningJob job;

    private MemoryLearningJob job(int workers) {
        ChatMemoryProperties properties = new ChatMemoryProperties(true, Duration.ofMinutes(5),
                Duration.ofMinutes(5), Duration.ofSeconds(30), workers, 100, 50);
        job = new MemoryLearningJob(due, mock(MemoryFactStore.class), memorySwitch, properties, mock(LlmSlots.class),
                mock(PlatformTransactionManager.class), new SimpleMeterRegistry(),
                Clock.fixed(NOW, ZoneOffset.UTC));
        return job;
    }

    @AfterEach
    void stopThePool() {
        if (job != null) {
            job.shutdown();
        }
    }

    @Test
    void theLeaseCheckRefusesALeaseUnderTwiceTheSlotsWorstCase() {
        assertThatThrownBy(() -> MemorySlot.check(Duration.ofSeconds(179), Duration.ofSeconds(90)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("chat-memory");
        assertThatThrownBy(() -> MemorySlot.check(Duration.ofMinutes(2), Duration.ofMinutes(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theLeaseCheckPassesAtTheDefaultsAndAtExactlyTwiceTheWorstCase() {
        assertThatCode(() -> MemorySlot.check(Duration.ofMinutes(5), Duration.ofSeconds(90))).doesNotThrowAnyException();
        assertThatCode(() -> MemorySlot.check(Duration.ofSeconds(180), Duration.ofSeconds(90))).doesNotThrowAnyException();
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

        job(1).runDue(NOW);
        gate.countDown();

        verify(due, timeout(2000)).releaseLease(rejected);
        verify(due, never()).releaseLease(first);
        verify(due, never()).releaseLease(second);
    }
}
