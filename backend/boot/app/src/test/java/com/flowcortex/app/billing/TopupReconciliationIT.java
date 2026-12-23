package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.reconcile.AgeingReconcileJob;
import com.flowcortex.billing.reconcile.DailyReconcileJob;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** The simulated provider answering reconciliation from the stored payment. */
@TestPropertySource(properties = {
    "flowcortex.billing.reconcile.ageing.enabled=true",
    "flowcortex.billing.reconcile.daily.enabled=true"})
class TopupReconciliationIT extends AbstractTopupIT {

    @Autowired
    private AgeingReconcileJob ageing;

    @Autowired
    private DailyReconcileJob daily;

    @Autowired
    private LedgerApplier applier;

    @Autowired
    private PaymentWebhookEventRepository inbox;

    @Test
    void onlyAnOrderPastItsTimeIsMovedAndNothingIsADisagreement() {
        String unpaid = olderThanTheFloor(SMALL);
        String open = olderThanTheFloor(SMALL);
        String paid = olderThanTheFloor(MEDIUM);
        runOut(unpaid);
        pay(paid);

        ageing.run();
        daily.run();

        assertThat(row(unpaid)).containsEntry("status", "expired");
        assertThat(row(open)).containsEntry("status", "pending");
        assertThat(row(paid)).containsEntry("status", "succeeded");
        for (String id : new String[] {unpaid, open, paid}) {
            assertThat(row(id).get("reconciled_at")).as("checked").isNotNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_drift_record WHERE transaction_id = ?",
                    Long.class, UUID.fromString(id))).isZero();
        }
    }

    @Test
    void aPaidNoticeRacingTheRecordedExpiryStillPaysAndCreditsOnce() throws InterruptedException {
        String id = olderThanTheFloor(SMALL);
        UUID payment = UUID.fromString(id);
        storeExactNotice(inbox, row(id));
        runOut(id);
        CountDownLatch start = new CountDownLatch(1);
        try {
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                List<CompletableFuture<Void>> running = Stream.<Runnable>of(applier::applyPending, ageing::run)
                        .map(task -> CompletableFuture.runAsync(() -> {
                            try {
                                start.await();
                            } catch (InterruptedException e) {
                                throw new IllegalStateException(e);
                            }
                            task.run();
                        }, pool))
                        .toList();
                start.countDown();
                running.forEach(CompletableFuture::join);
            }
            Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
            while (credits(payment) == 0) {
                assertThat(Instant.now()).as("waiting for the credit").isBefore(deadline);
                Thread.sleep(50);
            }

            assertThat(row(id)).containsEntry("status", "succeeded");
            assertThat(credits(payment)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_drift_record WHERE transaction_id = ?",
                    Long.class, payment)).isZero();
        } finally {
            jdbc.update("DELETE FROM credit_ledger WHERE source_id = ? AND kind = 'topup'", payment);
        }
    }

    private long credits(UUID payment) {
        return jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE source_id = ? AND kind = 'topup'",
                Long.class, payment);
    }

    /** Each order belongs to its own member, and is old enough for the ageing pass to ask about it. */
    private String olderThanTheFloor(String packageId) {
        String id = open(member(), packageId).get("id").asString();
        jdbc.update("UPDATE payment_transaction SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(20))), UUID.fromString(id));
        return id;
    }
}
