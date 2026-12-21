package com.flowcortex.app.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.ratelimit.PostgresRateLimitStore;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RateLimitStorePoolTest {

    @Test
    void opensLazilyAndClosesPool() {
        RateLimitStoreProperties props = new RateLimitStoreProperties(
                4, Duration.ofMillis(250), Duration.ofMillis(200), Duration.ofMillis(500));

        try (RateLimitStorePool pool = RateLimitStorePool.open(
                "jdbc:postgresql://127.0.0.1:1/nonexistent", "user", "pass", props)) {
            assertThat(pool.dataSource()).isNotNull();
        }
    }

    @Test
    void sweepLoopsUntilBatchDropsToOrBelowThreshold() {
        PostgresRateLimitStore store = mock(PostgresRateLimitStore.class);
        when(store.removeExpired(RateLimitSweep.BATCH_SIZE)).thenReturn(100, 50);

        new RateLimitSweep(store).sweep();

        verify(store, times(2)).removeExpired(RateLimitSweep.BATCH_SIZE);
    }
}
