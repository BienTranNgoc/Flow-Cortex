package com.flowcortex.llm.cooldown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.gateway.ModelVendor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class PostgresCooldownStoreTest {

    private static final Duration BOUND = Duration.ofMillis(250);

    private final MeterRegistry meters = new SimpleMeterRegistry();

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private final CooldownProperties properties = new CooldownProperties(true, 3, Duration.ofSeconds(5),
            Duration.ofSeconds(60), BOUND);

    private final CountDownLatch never = new CountDownLatch(1);

    private Logger storeLogger;

    @BeforeEach
    void captureLogs() {
        storeLogger = (Logger) LoggerFactory.getLogger(PostgresCooldownStore.class);
        logs.start();
        storeLogger.addAppender(logs);
    }

    @AfterEach
    void releaseEverything() {
        storeLogger.detachAppender(logs);
        never.countDown();
    }

    /** A pool that takes the caller's request and never answers it, like a connection on a dead network. */
    private DataSource silentDataSource() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenAnswer(call -> {
            try {
                never.await();
            } catch (InterruptedException interrupted) {
                throw new SQLException("abandoned", interrupted);
            }
            throw new SQLException("never answered");
        });
        return dataSource;
    }

    private double failOpen(String op) {
        var counter = meters.find("llm.cooldown.fail_open").tag("op", op).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void aDataSourceThatNeverAnswersFailsOpenAtTheBound() throws Exception {
        PostgresCooldownStore store = new PostgresCooldownStore(silentDataSource(), properties, meters);

        long started = System.nanoTime();
        var cooling = store.coolingAmong(List.of("gemini-a"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(cooling).isEmpty();
        assertThat(elapsed).isGreaterThanOrEqualTo(BOUND.minusMillis(10)).isLessThan(BOUND.plusMillis(50));
        assertThat(failOpen("read")).isEqualTo(1);
    }

    @Test
    void aWriteAndAListThatNeverAnswerFailOpenToo() throws Exception {
        PostgresCooldownStore store = new PostgresCooldownStore(silentDataSource(), properties, meters);

        assertThat(store.recordFailure("gemini-a", ModelVendor.GEMINI, "timeout").tripped()).isFalse();
        assertThat(store.active()).isEmpty();

        assertThat(failOpen("write")).isEqualTo(1);
        assertThat(failOpen("list")).isEqualTo(1);
    }

    @Test
    void anInterruptedCallerGetsAnEmptyAnswerWithItsFlagSetAndNoFailOpenCount() throws Exception {
        PostgresCooldownStore store = new PostgresCooldownStore(silentDataSource(), properties, meters);
        AtomicReference<Boolean> flagAfter = new AtomicReference<>();
        Thread caller = Thread.ofPlatform().start(() -> {
            Thread.currentThread().interrupt();
            assertThat(store.coolingAmong(List.of("gemini-a"))).isEmpty();
            flagAfter.set(Thread.currentThread().isInterrupted());
        });
        caller.join(2000);

        assertThat(flagAfter.get()).isTrue();
        assertThat(failOpen("read")).isZero();
    }

    @Test
    void onlyOneWarnPerMinuteCarriesTheFailuresSinceTheLast() throws Exception {
        MutableClock clock = new MutableClock();
        PostgresCooldownStore store = new PostgresCooldownStore(silentDataSource(), properties, meters, clock);

        for (int read = 0; read < 3; read++) {
            store.coolingAmong(List.of("gemini-a"));
        }
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("llm.cooldown.fail_open op=read")
                    .contains("failures_since_last_warn=1");
        });

        clock.advance(Duration.ofSeconds(61));
        store.coolingAmong(List.of("gemini-a"));

        assertThat(logs.list).hasSize(2);
        assertThat(logs.list.get(1).getFormattedMessage()).contains("failures_since_last_warn=3");
        assertThat(failOpen("read")).isEqualTo(4);
    }

    private static final class MutableClock extends Clock {

        private Instant now = Instant.parse("2026-11-27T10:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
