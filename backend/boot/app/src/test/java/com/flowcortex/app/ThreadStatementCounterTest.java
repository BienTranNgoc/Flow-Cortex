package com.flowcortex.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ThreadStatementCounterTest {

    @Test
    void countsOnlyTheStatementsOfTheCallingThread() throws InterruptedException {
        ThreadStatementCounter counter = new ThreadStatementCounter();
        ThreadStatementCounter.reset();
        assertThat(counter.inspect("select 1")).isEqualTo("select 1");

        AtomicInteger otherThreadCount = new AtomicInteger();
        Thread other = new Thread(() -> {
            counter.inspect("select 2");
            counter.inspect("select 3");
            otherThreadCount.set(ThreadStatementCounter.count());
        });
        other.start();
        other.join();

        assertThat(otherThreadCount).hasValue(2);
        assertThat(ThreadStatementCounter.count()).isEqualTo(1);
        ThreadStatementCounter.reset();
        assertThat(ThreadStatementCounter.count()).isZero();
    }
}
