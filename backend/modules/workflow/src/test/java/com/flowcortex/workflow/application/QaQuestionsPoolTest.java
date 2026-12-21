package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;

class QaQuestionsPoolTest {

    @Test
    void rejectsInvalidSizeOrNegativeQueueCapacity() {
        assertThatThrownBy(() -> new QaQuestionsPool.Threads(0, 10))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new QaQuestionsPool.Threads(1, -1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void executesTasksRejectsOverflowAndShutsDownCleanly() throws InterruptedException {
        QaQuestionsPool.Threads pool = new QaQuestionsPool.Threads(1, 0);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean ran = new AtomicBoolean(false);
        try {
            pool.execute(() -> {
                started.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                    ran.set(true);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> pool.execute(() -> { }))
                    .isInstanceOf(TaskRejectedException.class);
            release.countDown();
        } finally {
            pool.destroy();
        }
        assertThat(ran.get()).isTrue();
    }
}
