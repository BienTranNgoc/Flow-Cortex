package com.flowcortex.llm.catalog;

import com.flowcortex.llm.catalog.CatalogCapabilityRepository.CapabilityFlag;
import com.flowcortex.llm.catalog.CatalogModelRepository.ModelFields;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps {@link CatalogSnapshotHolder} current: one load at start-up, one after each committed admin write
 * ({@link CatalogChanged}) and one every refresh interval. Two loads never run at once, and a trigger that
 * arrives while a load runs is served by one more load after it, so a write that commits while the load is
 * reading the tables is in the snapshot when that load's holder finishes. A failed load keeps the previous
 * snapshot.
 */
@Component
class CatalogSnapshotLoader {

    private static final Logger LOG = LoggerFactory.getLogger(CatalogSnapshotLoader.class);
    private static final String RELOAD_COUNTER = "llm.catalog.reload";

    private final CatalogCapabilityRepository capabilities;
    private final CatalogModelRepository models;
    private final TransactionTemplate transactions;
    private final CatalogSnapshotHolder holder;
    private final MeterRegistry meters;
    private final AtomicBoolean reloadRequested = new AtomicBoolean();
    private final ReentrantLock loading = new ReentrantLock();

    CatalogSnapshotLoader(CatalogCapabilityRepository capabilities, CatalogModelRepository models,
            PlatformTransactionManager transactionManager, CatalogSnapshotHolder holder, MeterRegistry meters) {
        this.capabilities = capabilities;
        this.models = models;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setReadOnly(true);
        this.holder = holder;
        this.meters = meters;
    }

    @EventListener(ApplicationReadyEvent.class)
    void loadAtStartup() {
        reload();
    }

    @Scheduled(fixedDelayString = "${flowcortex.llm.catalog.refresh-interval:PT10S}")
    void reloadOnInterval() {
        reload();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void reloadAfterCommit(CatalogChanged event) {
        reload();
    }

    /**
     * Requests a load and runs it unless another thread is loading, in which case that thread's next pass
     * serves the request. The flag is re-checked after the unlock so a request set between the last pass and
     * the unlock is not lost.
     */
    private void reload() {
        reloadRequested.set(true);
        while (loading.tryLock()) {
            try {
                while (reloadRequested.getAndSet(false)) {
                    load();
                }
            } finally {
                loading.unlock();
            }
            if (!reloadRequested.get()) {
                return;
            }
        }
    }

    private void load() {
        try {
            holder.publish(transactions.execute(status -> read()));
            meters.counter(RELOAD_COUNTER, "outcome", "ok").increment();
        } catch (RuntimeException failure) {
            LOG.error("Catalog snapshot reload failed; the previous snapshot stays in use", failure);
            meters.counter(RELOAD_COUNTER, "outcome", "failed").increment();
        }
    }

    private CatalogSnapshot read() {
        Map<String, Boolean> capabilityOn = new HashMap<>();
        for (CapabilityFlag flag : capabilities.findAllBy()) {
            capabilityOn.put(flag.getCapability(), flag.getEnabled());
        }
        List<ModelRow> rows = models.findAllByOrderByCapabilityAscModelKeyAsc().stream().map(CatalogSnapshotLoader::row)
                .toList();
        return CatalogSnapshot.of(capabilityOn, rows);
    }

    private static ModelRow row(ModelFields fields) {
        return new ModelRow(fields.getCapability(), fields.getModelKey(), fields.getProviderKey(), fields.getMode(),
                fields.getEnabled(), fields.getNotImplemented());
    }
}
