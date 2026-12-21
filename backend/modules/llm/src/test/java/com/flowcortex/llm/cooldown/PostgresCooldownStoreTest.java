package com.flowcortex.llm.cooldown;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.api.LlmCooldown;
import com.flowcortex.llm.gateway.ModelVendor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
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

    @Test
    void coolingAmongReturnsEmptyWithoutTouchingDataSourceWhenCollectionEmpty() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        PostgresCooldownStore store = new PostgresCooldownStore(dataSource, properties, meters);

        assertThat(store.coolingAmong(List.of())).isEmpty();
        verify(dataSource, never()).getConnection();
    }

    @Test
    void failingDataSourceTriggersExecutionExceptionFailOpenAndUnwrapsRootCause() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        SQLException root = new SQLException("connection refused");
        when(dataSource.getConnection()).thenThrow(new SQLException("pool error", root));
        PostgresCooldownStore store = new PostgresCooldownStore(dataSource, properties, meters);

        assertThat(store.coolingAmong(List.of("gemini-a"))).isEmpty();
        assertThat(failOpen("read")).isEqualTo(1);
        assertThat(logs.list).singleElement().satisfies(event ->
                assertThat(event.getFormattedMessage()).contains("connection refused"));
    }

    @Test
    void coolingAmongRecordFailureAndActiveMapSuccessfulResultSets() throws Exception {
        OffsetDateTime until = OffsetDateTime.of(2026, 12, 10, 12, 0, 0, 0, ZoneOffset.UTC);

        DataSource readDs = singleRowDataSource(rs -> {
            when(rs.getString(1)).thenReturn("gemini-a");
            ResultSetMetaData meta = mock(ResultSetMetaData.class);
            when(meta.getColumnCount()).thenReturn(1);
            when(rs.getMetaData()).thenReturn(meta);
        });
        PostgresCooldownStore readStore = new PostgresCooldownStore(readDs, properties, meters);
        assertThat(readStore.coolingAmong(List.of("gemini-a", "gemini-b"))).isEqualTo(Set.of("gemini-a"));

        DataSource trippedDs = singleRowDataSource(rs -> {
            when(rs.getInt("failures")).thenReturn(3);
            when(rs.getObject("cooling_until", OffsetDateTime.class)).thenReturn(until);
        });
        PostgresCooldownStore.Trip tripped = new PostgresCooldownStore(trippedDs, properties, meters)
                .recordFailure("gemini-a", ModelVendor.GEMINI, "TIMEOUT");
        assertThat(tripped.tripped()).isTrue();
        assertThat(tripped.until()).isEqualTo(until.toInstant());

        DataSource belowThresholdDs = singleRowDataSource(rs -> {
            when(rs.getInt("failures")).thenReturn(2);
            when(rs.getObject("cooling_until", OffsetDateTime.class)).thenReturn(until);
        });
        assertThat(new PostgresCooldownStore(belowThresholdDs, properties, meters)
                .recordFailure("gemini-a", ModelVendor.GEMINI, "timeout").tripped()).isFalse();

        DataSource nullUntilDs = singleRowDataSource(rs -> {
            when(rs.getInt("failures")).thenReturn(3);
            when(rs.getObject("cooling_until", OffsetDateTime.class)).thenReturn(null);
        });
        assertThat(new PostgresCooldownStore(nullUntilDs, properties, meters)
                .recordFailure("gemini-a", ModelVendor.GEMINI, "timeout").tripped()).isFalse();

        DataSource listDs = singleRowDataSource(rs -> {
            when(rs.getString("vendor")).thenReturn("gemini");
            when(rs.getString("model_key")).thenReturn("gemini-a");
            when(rs.getObject("cooling_until", OffsetDateTime.class)).thenReturn(until);
            when(rs.getString("reason")).thenReturn("timeout");
        });
        List<LlmCooldown> active = new PostgresCooldownStore(listDs, properties, meters).active();
        assertThat(active).containsExactly(new LlmCooldown("gemini", "gemini-a", until.toInstant(), "timeout"));
    }

    @FunctionalInterface
    private interface ResultSetConfigurer {
        void configure(ResultSet rs) throws SQLException;
    }

    private static DataSource singleRowDataSource(ResultSetConfigurer configurer) throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true, false);
        configurer.configure(rs);
        return dataSource;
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
