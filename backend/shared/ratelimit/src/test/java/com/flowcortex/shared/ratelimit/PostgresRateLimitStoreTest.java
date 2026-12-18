package com.flowcortex.shared.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.EstimationProbe;
import io.github.bucket4j.TimeMeter;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.proxy.RemoteBucketBuilder;
import io.github.bucket4j.postgresql.PostgreSQLSelectForUpdateBasedProxyManager;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class PostgresRateLimitStoreTest {

    @Test
    @SuppressWarnings("unchecked")
    void delegatesConsumeEstimateAndRemoveExpiredToProxyManager() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        new PostgresRateLimitStore(dataSource);

        TimeMeter wallClock = new TimeMeter() {
            @Override
            public long currentTimeNanos() {
                return 1_000_000_000L;
            }

            @Override
            public boolean isWallClockBased() {
                return true;
            }
        };
        PostgresRateLimitStore store = new PostgresRateLimitStore(dataSource, wallClock);

        PostgreSQLSelectForUpdateBasedProxyManager<String> proxyManager =
                mock(PostgreSQLSelectForUpdateBasedProxyManager.class);
        RemoteBucketBuilder<String> builder = mock(RemoteBucketBuilder.class);
        BucketProxy bucket = mock(BucketProxy.class);

        when(proxyManager.builder()).thenReturn(builder);
        when(builder.build(eq("k1"), any(Supplier.class))).thenAnswer(inv -> {
            Supplier<BucketConfiguration> cfg = inv.getArgument(1);
            assertThat(cfg.get().getBandwidths()).hasSize(1);
            return bucket;
        });

        Field bucketsField = PostgresRateLimitStore.class.getDeclaredField("buckets");
        bucketsField.setAccessible(true);
        bucketsField.set(store, proxyManager);

        when(bucket.tryConsumeAndReturnRemaining(1))
                .thenReturn(ConsumptionProbe.consumed(4, 0))
                .thenReturn(ConsumptionProbe.rejected(0, 2_500_000_000L, 0));

        Duration period = Duration.ofMinutes(1);
        assertThat(store.tryConsume("k1", 5, period)).isEmpty();
        assertThat(store.tryConsume("k1", 5, period)).contains(Duration.ofNanos(2_500_000_000L));

        EstimationProbe rejectedEstimate = mock(EstimationProbe.class);
        when(rejectedEstimate.canBeConsumed()).thenReturn(false);
        when(rejectedEstimate.getNanosToWaitForRefill()).thenReturn(1_500_000_000L);
        when(bucket.estimateAbilityToConsume(1))
                .thenReturn(EstimationProbe.canBeConsumed(3))
                .thenReturn(rejectedEstimate);

        assertThat(store.estimate("k1", 5, period)).isEmpty();
        assertThat(store.estimate("k1", 5, period)).contains(Duration.ofNanos(1_500_000_000L));

        store.consume("k1", 5, period);
        verify(bucket).tryConsume(1);

        when(proxyManager.removeExpired(50)).thenReturn(7);
        assertThat(store.removeExpired(50)).isEqualTo(7);
    }
}
