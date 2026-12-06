package com.flowcortex.llm.cooldown;

import com.flowcortex.llm.api.LlmCooldown;
import com.flowcortex.llm.api.LlmCooldowns;
import com.flowcortex.llm.gateway.ModelVendor;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Failure counts and cooldowns in the {@code llm_model_cooldown} table, one row per model, shared by every
 * backend instance. Every operation is bounded to the store timeout on the calling thread: the statement
 * runs on a virtual thread and the caller stops waiting for it at the bound, because a pool or statement
 * timeout cannot reach a connection whose network has gone silent. A failed or slow operation answers "not
 * cooling" or "nothing recorded" and is counted in {@code llm.cooldown.fail_open}.
 */
public class PostgresCooldownStore implements LlmCooldowns {

    private static final Logger LOG = LoggerFactory.getLogger(PostgresCooldownStore.class);

    private static final long WARN_INTERVAL_MILLIS = Duration.ofSeconds(60).toMillis();

    /**
     * The failure count after this failure: one more inside the window, otherwise a new window at 1. The row
     * lock of ON CONFLICT DO UPDATE serialises concurrent failures, so the counts are 1, 2, 3 and exactly one
     * failure reaches the threshold.
     */
    private static final String NEXT_FAILURES = "CASE WHEN c.window_started_at > now() - "
            + "CAST(:windowMs AS double precision) * interval '1 millisecond' THEN c.failures + 1 ELSE 1 END";

    private static final String RECORD_FAILURE = """
            INSERT INTO llm_model_cooldown AS c
                (model_key, vendor, window_started_at, failures, cooling_until, reason, updated_at)
            VALUES (:model, :vendor, now(), 1,
                    CASE WHEN CAST(:threshold AS integer) <= 1
                         THEN now() + CAST(:durationMs AS double precision) * interval '1 millisecond' END,
                    :reason, now())
            ON CONFLICT (model_key) DO UPDATE SET
                failures = %1$s,
                window_started_at = CASE WHEN c.window_started_at > now()
                        - CAST(:windowMs AS double precision) * interval '1 millisecond'
                    THEN c.window_started_at ELSE now() END,
                cooling_until = CASE WHEN %1$s = :threshold
                    THEN now() + CAST(:durationMs AS double precision) * interval '1 millisecond'
                    ELSE c.cooling_until END,
                reason = CASE WHEN %1$s = :threshold THEN excluded.reason ELSE c.reason END,
                updated_at = now()
            RETURNING failures, cooling_until
            """.formatted(NEXT_FAILURES);

    /** What one recorded failure did: {@code until} is set only when this failure started a cooldown. */
    public record Trip(boolean tripped, Instant until) {

        static final Trip NONE = new Trip(false, null);
    }

    private final JdbcClient jdbc;

    private final CooldownProperties properties;

    private final MeterRegistry meters;

    private final Clock clock;

    private long pendingFailOpens;

    private long lastWarnMillis;

    private boolean warned;

    public PostgresCooldownStore(DataSource dataSource, CooldownProperties properties, MeterRegistry meters) {
        this(dataSource, properties, meters, Clock.systemUTC());
    }

    PostgresCooldownStore(DataSource dataSource, CooldownProperties properties, MeterRegistry meters, Clock clock) {
        this.jdbc = JdbcClient.create(dataSource);
        this.properties = properties;
        this.meters = meters;
        this.clock = clock;
    }

    /** The members of {@code models} that are cooling now; empty when none is or the store cannot answer. */
    public Set<String> coolingAmong(Collection<String> models) {
        if (models.isEmpty()) {
            return Set.of();
        }
        List<String> keys = List.copyOf(models);
        return bounded("read", Set.of(), () -> new HashSet<>(jdbc.sql(
                "SELECT model_key FROM llm_model_cooldown WHERE model_key IN (:models) AND cooling_until > now()")
                .param("models", keys)
                .query(String.class)
                .list()));
    }

    /**
     * Counts one model fault against {@code model} ({@code reason} is the failure kind, such as
     * {@code timeout}). Returns the trip when this failure was the one that reached the threshold.
     */
    public Trip recordFailure(String model, ModelVendor vendor, String reason) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(vendor, "vendor");
        String kind = Objects.requireNonNull(reason, "reason").toLowerCase(Locale.ROOT);
        return bounded("write", Trip.NONE, () -> jdbc.sql(RECORD_FAILURE)
                .param("model", model)
                .param("vendor", vendor.tag())
                .param("reason", kind)
                .param("threshold", properties.failureThreshold())
                .param("windowMs", properties.failureWindow().toMillis())
                .param("durationMs", properties.duration().toMillis())
                .query((rows, index) -> {
                    boolean tripped = rows.getInt("failures") == properties.failureThreshold();
                    OffsetDateTime until = rows.getObject("cooling_until", OffsetDateTime.class);
                    return tripped && until != null ? new Trip(true, until.toInstant()) : Trip.NONE;
                })
                .single());
    }

    @Override
    public List<LlmCooldown> active() {
        return bounded("list", List.of(), () -> jdbc.sql("""
                SELECT vendor, model_key, cooling_until, reason FROM llm_model_cooldown
                WHERE cooling_until > now() ORDER BY cooling_until, model_key""")
                .query((rows, index) -> new LlmCooldown(
                        rows.getString("vendor"),
                        rows.getString("model_key"),
                        rows.getObject("cooling_until", OffsetDateTime.class).toInstant(),
                        rows.getString("reason")))
                .list());
    }

    private <T> T bounded(String op, T failedOpen, Supplier<T> statement) {
        FutureTask<T> task = new FutureTask<>(statement::get);
        Thread.ofVirtual().name("llm-cooldown-" + op).start(task);
        try {
            return task.get(properties.storeTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return failedOpen;
        } catch (TimeoutException timedOut) {
            task.cancel(true);
            failOpen(op, timedOut);
            return failedOpen;
        } catch (ExecutionException failed) {
            failOpen(op, failed.getCause());
            return failedOpen;
        }
    }

    private void failOpen(String op, Throwable cause) {
        Counter.builder("llm.cooldown.fail_open")
                .description("Cooldown store operations that failed or ran out and went on as if nothing cooled")
                .tag("op", op)
                .register(meters)
                .increment();
        long failures = 0;
        synchronized (this) {
            pendingFailOpens++;
            long now = clock.millis();
            if (!warned || now - lastWarnMillis >= WARN_INTERVAL_MILLIS) {
                warned = true;
                lastWarnMillis = now;
                failures = pendingFailOpens;
                pendingFailOpens = 0;
            }
        }
        if (failures > 0) {
            Throwable root = cause;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            LOG.warn("llm.cooldown.fail_open op={} failures_since_last_warn={} cause={}: {}", op, failures,
                    root.getClass().getSimpleName(), root.getMessage());
        }
    }
}
