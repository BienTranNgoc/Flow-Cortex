package com.flowcortex.app.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.llm.api.LlmCooldown;
import com.flowcortex.llm.cooldown.CooldownProperties;
import com.flowcortex.llm.cooldown.CooldownStorePool;
import com.flowcortex.llm.cooldown.PostgresCooldownStore;
import com.flowcortex.llm.cooldown.PostgresCooldownStore.Trip;
import com.flowcortex.llm.gateway.ModelVendor;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The cooldown store on its own pool: shared counting, one trip, listing, and failing open within the bound. */
class LlmCooldownStoreIT extends AbstractPostgresBootTest {

    private static final Duration FIVE_SECONDS = Duration.ofSeconds(5);
    private static final Duration SIXTY_SECONDS = Duration.ofSeconds(60);
    private static final Duration BOUND = Duration.ofMillis(250);
    private static final String GEMINI_MODEL = "gemini-it-model";
    private static final String ARK_MODEL = "seed-2-0-mini-260428";
    private static final String OLLAMA_MODEL = "ollama/qwen2.5:3b";
    private static final String TTS_MODEL = "tts/vieneu-v3-turbo";

    private final List<CooldownStorePool> pools = new ArrayList<>();

    private final MeterRegistry meters = new SimpleMeterRegistry();

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void emptyTheTable() throws SQLException {
        try (Connection connection = plainConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DELETE FROM llm_model_cooldown");
        }
    }

    @AfterEach
    void closePools() {
        pools.forEach(CooldownStorePool::close);
        pools.clear();
    }

    private PostgresCooldownStore store(Duration window, Duration duration) {
        CooldownProperties properties = new CooldownProperties(true, 3, window, duration, BOUND);
        CooldownStorePool pool = CooldownStorePool.open(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword(), properties);
        pools.add(pool);
        return new PostgresCooldownStore(pool.dataSource(), properties, meters);
    }

    private PostgresCooldownStore store() {
        return store(FIVE_SECONDS, SIXTY_SECONDS);
    }

    private static Connection plainConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static int failuresOf(String model) throws SQLException {
        try (Connection connection = plainConnection(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(
                        "SELECT failures FROM llm_model_cooldown WHERE model_key = '" + model + "'")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private double failOpen(String op) {
        var counter = meters.find("llm.cooldown.fail_open").tag("op", op).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void threeFailuresWithinTheWindowTripOnce() {
        PostgresCooldownStore first = store();
        PostgresCooldownStore second = store();

        Trip one = first.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "timeout");
        Trip two = second.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "upstream");
        assertThat(one.tripped()).isFalse();
        assertThat(two.tripped()).isFalse();
        assertThat(first.coolingAmong(List.of(GEMINI_MODEL))).isEmpty();

        Instant before = Instant.now();
        Trip three = first.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "quota_exceeded");

        assertThat(three.tripped()).isTrue();
        assertThat(three.until()).isBetween(before.plus(SIXTY_SECONDS).minusSeconds(2),
                Instant.now().plus(SIXTY_SECONDS).plusSeconds(2));
        assertThat(second.coolingAmong(List.of(GEMINI_MODEL))).containsExactly(GEMINI_MODEL);

        Trip four = second.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "timeout");
        assertThat(four.tripped()).as("a fourth failure in the same window does not trip again").isFalse();
        assertThat(second.active()).singleElement().satisfies(cooling -> {
            assertThat(cooling.reason()).isEqualTo("quota_exceeded");
            assertThat(cooling.until()).isEqualTo(three.until());
        });
    }

    @Test
    void failuresSpreadPastTheWindowDoNotTrip() throws Exception {
        PostgresCooldownStore store = store(Duration.ofMillis(200), SIXTY_SECONDS);

        for (int failure = 0; failure < 3; failure++) {
            assertThat(store.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "timeout").tripped()).isFalse();
            Thread.sleep(300);
        }

        assertThat(failuresOf(GEMINI_MODEL)).as("each failure opened a new window at 1").isEqualTo(1);
        assertThat(store.coolingAmong(List.of(GEMINI_MODEL))).isEmpty();
    }

    @Test
    void concurrentFailuresAreAllCountedAndTripOnce() throws Exception {
        PostgresCooldownStore store = store();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newFixedThreadPool(3)) {
            List<Future<Trip>> trips = new ArrayList<>();
            for (int thread = 0; thread < 3; thread++) {
                trips.add(threads.submit(() -> {
                    start.await();
                    return store.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "upstream");
                }));
            }
            start.countDown();
            List<Trip> results = new ArrayList<>();
            for (Future<Trip> trip : trips) {
                results.add(trip.get(5, TimeUnit.SECONDS));
            }
            assertThat(results).filteredOn(Trip::tripped).hasSize(1);
        }

        assertThat(failuresOf(GEMINI_MODEL)).isEqualTo(3);
        assertThat(store.coolingAmong(List.of(GEMINI_MODEL))).containsExactly(GEMINI_MODEL);
    }

    @Test
    void anOllamaModelCoolsDownAndIsListedWithItsVendor() throws SQLException {
        PostgresCooldownStore store = store();

        for (int failure = 0; failure < 2; failure++) {
            assertThat(store.recordFailure(OLLAMA_MODEL, ModelVendor.OLLAMA, "unreachable").tripped()).isFalse();
        }
        Trip three = store.recordFailure(OLLAMA_MODEL, ModelVendor.OLLAMA, "unreachable");

        assertThat(three.tripped()).isTrue();
        assertThat(failOpen("write")).as("the vendor CHECK accepted the row").isZero();
        assertThat(failuresOf(OLLAMA_MODEL)).isEqualTo(3);
        assertThat(store.coolingAmong(List.of(OLLAMA_MODEL))).containsExactly(OLLAMA_MODEL);
        assertThat(store.active()).singleElement().satisfies(cooling -> {
            assertThat(cooling.model()).isEqualTo(OLLAMA_MODEL);
            assertThat(cooling.vendor()).isEqualTo("ollama");
        });
    }

    @Test
    void aTtsModelCoolsDownAndIsListedWithItsVendor() throws SQLException {
        PostgresCooldownStore store = store();

        for (int failure = 0; failure < 2; failure++) {
            assertThat(store.recordFailure(TTS_MODEL, ModelVendor.TTS, "unreachable").tripped()).isFalse();
        }
        Trip three = store.recordFailure(TTS_MODEL, ModelVendor.TTS, "unreachable");

        assertThat(three.tripped()).isTrue();
        assertThat(failOpen("write")).as("the vendor CHECK accepted the row").isZero();
        assertThat(failuresOf(TTS_MODEL)).isEqualTo(3);
        assertThat(store.active()).singleElement().satisfies(cooling -> {
            assertThat(cooling.model()).isEqualTo(TTS_MODEL);
            assertThat(cooling.vendor()).isEqualTo("tts");
        });
    }

    @Test
    void theVendorCheckIsNamedAndAllowsExactlyTheFourVendors() throws SQLException {
        try (Connection connection = plainConnection(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint"
                        + " WHERE conrelid = 'llm_model_cooldown'::regclass AND contype = 'c'"
                        + " AND pg_get_constraintdef(oid) LIKE '%vendor%'")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualTo("llm_model_cooldown_vendor_check");
            assertThat(rows.getString(2)).contains("gemini", "ark", "ollama", "tts");
            assertThat(rows.next()).as("one vendor CHECK only").isFalse();
        }
    }

    @Test
    void coolingAmongReturnsOnlyCoolingModelsOfTheChain() {
        PostgresCooldownStore store = store();
        for (int failure = 0; failure < 3; failure++) {
            store.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "timeout");
            store.recordFailure("gemini-other-cooling", ModelVendor.GEMINI, "timeout");
        }
        store.recordFailure("gemini-one-failure", ModelVendor.GEMINI, "timeout");

        assertThat(store.coolingAmong(List.of(GEMINI_MODEL, "gemini-one-failure", "gemini-never-failed")))
                .containsExactly(GEMINI_MODEL);
        assertThat(store.coolingAmong(List.of())).isEmpty();
    }

    @Test
    void activeListsSoonestEndFirstAndSkipsEnded() throws Exception {
        PostgresCooldownStore longCooldown = store(FIVE_SECONDS, SIXTY_SECONDS);
        PostgresCooldownStore shortCooldown = store(FIVE_SECONDS, Duration.ofMillis(600));
        for (int failure = 0; failure < 3; failure++) {
            longCooldown.recordFailure(ARK_MODEL, ModelVendor.ARK, "timeout");
        }
        for (int failure = 0; failure < 3; failure++) {
            shortCooldown.recordFailure(GEMINI_MODEL, ModelVendor.GEMINI, "upstream");
        }

        List<LlmCooldown> both = longCooldown.active();
        assertThat(both).extracting(LlmCooldown::model).containsExactly(GEMINI_MODEL, ARK_MODEL);
        assertThat(both.get(1).vendor()).isEqualTo("ark");
        assertThat(both.get(1).reason()).isEqualTo("timeout");
        assertThat(both.get(1).until()).isAfter(Instant.now().plusSeconds(55));

        Thread.sleep(700);

        assertThat(longCooldown.active()).extracting(LlmCooldown::model).containsExactly(ARK_MODEL);
    }

    @Test
    void aStoreStatementOverTheTimeoutFailsOpen() throws Exception {
        PostgresCooldownStore store = store();
        store.coolingAmong(List.of(GEMINI_MODEL));

        try (Connection locker = plainConnection()) {
            locker.setAutoCommit(false);
            try (Statement lock = locker.createStatement()) {
                lock.execute("LOCK TABLE llm_model_cooldown IN ACCESS EXCLUSIVE MODE");
            }
            long started = System.nanoTime();
            Set<String> cooling = store.coolingAmong(List.of(GEMINI_MODEL));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
            locker.rollback();

            assertThat(cooling).isEmpty();
            assertThat(elapsed).isLessThan(BOUND.plusMillis(50));
        }
        assertThat(failOpen("read")).isEqualTo(1);
    }

    @Test
    void aConnectionKilledMidStatementFailsOpenWithinTheBound() throws Exception {
        PostgresCooldownStore store = store();
        store.coolingAmong(List.of(GEMINI_MODEL));

        try (Connection locker = plainConnection(); ExecutorService reader = Executors.newSingleThreadExecutor()) {
            locker.setAutoCommit(false);
            try (Statement lock = locker.createStatement()) {
                lock.execute("LOCK TABLE llm_model_cooldown IN ACCESS EXCLUSIVE MODE");
            }
            Future<Duration> read = reader.submit(() -> {
                long started = System.nanoTime();
                assertThat(store.coolingAmong(List.of(GEMINI_MODEL))).isEmpty();
                return Duration.ofNanos(System.nanoTime() - started);
            });
            Thread.sleep(80);
            try (Statement kill = locker.createStatement()) {
                kill.execute("SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                        + "WHERE application_name = 'llm-cooldown-store' AND state = 'active'");
            }

            assertThat(read.get(2, TimeUnit.SECONDS)).isLessThan(BOUND.plusMillis(50));
            locker.rollback();
        }
        assertThat(failOpen("read")).isEqualTo(1);
    }
}
