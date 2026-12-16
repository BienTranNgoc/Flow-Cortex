package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.flowcortex.llm.catalog.CatalogCapabilityRepository.CapabilityFlag;
import com.flowcortex.llm.catalog.CatalogModelRepository.ModelFields;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;

class CatalogSnapshotLoaderTest {

    private final CatalogCapabilityRepository capabilities = mock(CatalogCapabilityRepository.class);
    private final CatalogModelRepository models = mock(CatalogModelRepository.class);
    private final CatalogSnapshotHolder holder = new CatalogSnapshotHolder();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final CatalogSnapshotLoader loader = new CatalogSnapshotLoader(capabilities, models,
            mock(PlatformTransactionManager.class), holder, meters);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(CatalogSnapshotLoader.class);

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
    }

    private record Flag(String capability, boolean enabled) implements CapabilityFlag {

        @Override
        public String getCapability() {
            return capability;
        }

        @Override
        public Boolean getEnabled() {
            return enabled;
        }
    }

    private record Fields(String capability, String modelKey, String tier) implements ModelFields {

        Fields(String capability, String modelKey) {
            this(capability, modelKey, "standard");
        }

        @Override
        public String getCapability() {
            return capability;
        }

        @Override
        public String getModelKey() {
            return modelKey;
        }

        @Override
        public String getProviderKey() {
            return "gemini";
        }

        @Override
        public String getMode() {
            return "text";
        }

        @Override
        public Boolean getEnabled() {
            return true;
        }

        @Override
        public Boolean getNotImplemented() {
            return false;
        }

        @Override
        public String getTier() {
            return tier;
        }
    }

    private void database(boolean translateOn) {
        doReturn(List.of(new Flag("translate", translateOn))).when(capabilities).findAllBy();
        doReturn(List.of(new Fields("translate", "gemini-3.8-flash"))).when(models)
                .findAllByOrderByCapabilityAscModelKeyAsc();
    }

    private double count(String outcome) {
        var counter = meters.find("llm.catalog.reload").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void theStartupLoadPrimesTheSnapshot() {
        database(true);

        loader.loadAtStartup();

        assertThat(holder.get().primed()).isTrue();
        assertThat(holder.get().capabilityOn()).containsEntry("translate", true);
        assertThat(holder.get().rows("translate")).extracting(ModelRow::modelKey).containsExactly("gemini-3.8-flash");
        assertThat(holder.get().rows("translate")).extracting(ModelRow::tier).containsExactly("standard");
        assertThat(count("ok")).isEqualTo(1);
    }

    @Test
    void aStartupFailureLeavesTheSnapshotUnprimedAndTheNextIntervalTriesAgain() {
        when(capabilities.findAllBy()).thenThrow(new IllegalStateException("db down"));

        loader.loadAtStartup();

        assertThat(holder.get().primed()).isFalse();
        assertThat(count("failed")).isEqualTo(1);

        database(true);
        loader.reloadOnInterval();

        assertThat(holder.get().primed()).isTrue();
        assertThat(count("ok")).isEqualTo(1);
    }

    @Test
    void aFailedReloadKeepsTheLastSnapshotLogsErrorAndCountsFailed() {
        database(true);
        loader.loadAtStartup();
        when(capabilities.findAllBy()).thenThrow(new IllegalStateException("db down"));

        loader.reloadOnInterval();

        assertThat(holder.get().capabilityOn()).containsEntry("translate", true);
        assertThat(count("failed")).isEqualTo(1);
        assertThat(count("ok")).isEqualTo(1);
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.ERROR));
    }

    @Test
    void aSnapshotThatReadsAHalfWrittenFailureNeverReplacesTheOldOne() {
        database(true);
        loader.loadAtStartup();
        when(capabilities.findAllBy()).thenReturn(List.of(new Flag("translate", false)));
        when(models.findAllByOrderByCapabilityAscModelKeyAsc()).thenThrow(new IllegalStateException("cut"));

        loader.reloadOnInterval();

        assertThat(holder.get().capabilityOn()).containsEntry("translate", true);
    }

    @Test
    void overlappingTriggersNeverRunTwoLoadsAtOnceAndOneMoreLoadFollows() throws Exception {
        CountDownLatch inFirstLoad = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        when(models.findAllByOrderByCapabilityAscModelKeyAsc()).thenReturn(List.of());
        when(capabilities.findAllBy()).thenAnswer(call -> {
            int concurrent = running.incrementAndGet();
            maxRunning.accumulateAndGet(concurrent, Math::max);
            try {
                if (reads.incrementAndGet() == 1) {
                    inFirstLoad.countDown();
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                }
                return List.of(new Flag("translate", true));
            } finally {
                running.decrementAndGet();
            }
        });

        Thread first = new Thread(loader::reloadOnInterval);
        first.start();
        assertThat(inFirstLoad.await(10, TimeUnit.SECONDS)).isTrue();
        loader.reloadOnInterval();

        assertThat(reads).hasValue(1);

        release.countDown();
        first.join(10_000);

        assertThat(first.isAlive()).isFalse();
        assertThat(reads).hasValue(2);
        assertThat(maxRunning).hasValue(1);
    }

    @Test
    void anAdminWriteThatCommitsWhileAReloadIsReadingIsInTheSnapshotWhenThatReloadFinishes() throws Exception {
        CountDownLatch inFirstLoad = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean firstRead = new AtomicBoolean(true);
        AtomicReference<Boolean> videoOn = new AtomicReference<>(true);
        when(models.findAllByOrderByCapabilityAscModelKeyAsc()).thenReturn(List.of());
        when(capabilities.findAllBy()).thenAnswer(call -> {
            boolean seen = videoOn.get();
            if (firstRead.getAndSet(false)) {
                inFirstLoad.countDown();
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return List.of(new Flag("generate_video", seen));
        });

        Thread interval = new Thread(loader::reloadOnInterval);
        interval.start();
        assertThat(inFirstLoad.await(10, TimeUnit.SECONDS)).isTrue();

        videoOn.set(false);
        loader.reloadAfterCommit(new CatalogChanged());
        release.countDown();
        interval.join(10_000);

        assertThat(interval.isAlive()).isFalse();
        assertThat(holder.get().capabilityOn()).containsEntry("generate_video", false);
    }
}
