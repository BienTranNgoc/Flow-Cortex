package com.flowcortex.app.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.CreditReservations;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.credit.api.ReservationStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = "flowcortex.credits.enabled=true")
class CreditReservationsIT extends AbstractPostgresBootTest {

    @Autowired
    private CreditReservations reservations;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> createdUsers = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID userId : createdUsers) {
            jdbc.update("DELETE FROM credit_reservation WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM credit_ledger WHERE user_id = ?", userId);
            jdbc.update("DELETE FROM credit_wallet WHERE user_id = ?", userId);
        }
        createdUsers.clear();
    }

    private UUID walletWith(long balance) {
        UUID userId = UUID.randomUUID();
        createdUsers.add(userId);
        jdbc.update("INSERT INTO credit_wallet (user_id, balance) VALUES (?, ?)", userId, balance);
        return userId;
    }

    private long balanceOf(UUID userId) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, userId);
    }

    @Test
    void reserveSettlePartialRefundsRemainderAndWritesLedgerRowWithSourceColumns() {
        UUID userId = walletWith(100);
        UUID turnId = UUID.randomUUID();
        UUID botId = UUID.randomUUID();

        CreditReservation reserved = reservations.reserve(userId, "teammate_turn", turnId, botId, 60);
        assertThat(reserved.status()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(reserved.reservedAmount()).isEqualTo(60);
        assertThat(reserved.settledAmount()).isNull();
        assertThat(balanceOf(userId)).isEqualTo(40);

        CreditReservation settled = reservations.settle(reserved.id(), 25);
        assertThat(settled.status()).isEqualTo(ReservationStatus.SETTLED);
        assertThat(settled.settledAmount()).isEqualTo(25L);
        assertThat(balanceOf(userId)).isEqualTo(75);

        List<Map<String, Object>> ledgerRows = jdbc.queryForList(
                "SELECT kind, amount, source_kind, source_id, scope_id FROM credit_ledger WHERE user_id = ?", userId);
        assertThat(ledgerRows).hasSize(1);
        assertThat(ledgerRows.getFirst().get("kind")).isEqualTo("debit");
        assertThat(ledgerRows.getFirst().get("amount")).isEqualTo(25L);
        assertThat(ledgerRows.getFirst().get("source_kind")).isEqualTo("teammate_turn");
        assertThat(ledgerRows.getFirst().get("source_id")).isEqualTo(turnId);
        assertThat(ledgerRows.getFirst().get("scope_id")).isEqualTo(botId);

        // Idempotent second settle & release after settle
        assertThat(reservations.settle(reserved.id(), 10)).isEqualTo(settled);
        assertThat(reservations.release(reserved.id())).isEqualTo(settled);
        assertThat(balanceOf(userId)).isEqualTo(75);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE user_id = ?", Long.class, userId))
                .isEqualTo(1L);
    }

    @Test
    void settleZeroRefundsFullAmountAndWritesZeroLedgerRows() {
        UUID userId = walletWith(100);
        CreditReservation reserved = reservations.reserve(userId, "teammate_turn", UUID.randomUUID(), null, 40);

        CreditReservation settled = reservations.settle(reserved.id(), 0);

        assertThat(settled.status()).isEqualTo(ReservationStatus.SETTLED);
        assertThat(settled.settledAmount()).isEqualTo(0L);
        assertThat(balanceOf(userId)).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE user_id = ?", Long.class, userId))
                .isZero();
    }

    @Test
    void settleAboveReservedIsRejectedAndKeepsReservationOpen() {
        UUID userId = walletWith(100);
        CreditReservation reserved = reservations.reserve(userId, "teammate_turn", UUID.randomUUID(), null, 30);

        assertThatThrownBy(() -> reservations.settle(reserved.id(), 31))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(balanceOf(userId)).isEqualTo(70);
    }

    @Test
    void releaseRefundsFullAmountWritesZeroLedgerRowsAndIsIdempotent() {
        UUID userId = walletWith(100);
        CreditReservation reserved = reservations.reserve(userId, "teammate_turn", UUID.randomUUID(), null, 45);
        assertThat(balanceOf(userId)).isEqualTo(55);

        CreditReservation released = reservations.release(reserved.id());
        assertThat(released.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(released.settledAmount()).isNull();
        assertThat(balanceOf(userId)).isEqualTo(100);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE user_id = ?", Long.class, userId))
                .isZero();

        assertThat(reservations.release(reserved.id())).isEqualTo(released);
        assertThat(reservations.settle(reserved.id(), 10)).isEqualTo(released);
        assertThat(balanceOf(userId)).isEqualTo(100);
    }

    @Test
    void reserveThrowsInsufficientCreditsWithoutModifyingWallet() {
        UUID userId = walletWith(20);

        assertThatThrownBy(() -> reservations.reserve(userId, "teammate_turn", UUID.randomUUID(), null, 50))
                .isInstanceOf(InsufficientCreditsException.class)
                .satisfies(ex -> {
                    InsufficientCreditsException ice = (InsufficientCreditsException) ex;
                    assertThat(ice.balance()).isEqualTo(20);
                    assertThat(ice.required()).isEqualTo(50);
                });
        assertThat(balanceOf(userId)).isEqualTo(20);
    }

    @Test
    void concurrentReservesNeverOverdraftWallet() throws Exception {
        UUID userId = walletWith(100);
        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        reservations.reserve(userId, "teammate_turn", UUID.randomUUID(), null, 60);
                        succeeded.incrementAndGet();
                    } catch (InsufficientCreditsException e) {
                        insufficient.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(succeeded.get()).isEqualTo(1);
        assertThat(insufficient.get()).isEqualTo(threads - 1);
        assertThat(balanceOf(userId)).isEqualTo(40);
    }

    @Test
    void spentSinceCombinesSettledDebitsAndActiveReservationsAcrossScopes() {
        Instant before = Instant.now().minusSeconds(60);
        UUID user1 = walletWith(500);
        UUID user2 = walletWith(500);
        UUID botA = UUID.randomUUID();
        UUID botB = UUID.randomUUID();
        String kind = "teammate_test_" + UUID.randomUUID().toString().substring(0, 8);

        // user1 + botA: settled 30 (from 50)
        CreditReservation r1 = reservations.reserve(user1, kind, UUID.randomUUID(), botA, 50);
        reservations.settle(r1.id(), 30);

        // user1 + botA: active reserved 40
        reservations.reserve(user1, kind, UUID.randomUUID(), botA, 40);

        // user1 + botB: released 80 (must not count)
        CreditReservation rReleased = reservations.reserve(user1, kind, UUID.randomUUID(), botB, 80);
        reservations.release(rReleased.id());

        // user2 + botB: settled 20
        CreditReservation r2 = reservations.reserve(user2, kind, UUID.randomUUID(), botB, 20);
        reservations.settle(r2.id(), 20);

        assertThat(reservations.spentSince(null, kind, null, before)).isEqualTo(90L);
        assertThat(reservations.spentSince(user1, kind, null, before)).isEqualTo(70L);
        assertThat(reservations.spentSince(user1, kind, botA, before)).isEqualTo(70L);
        assertThat(reservations.spentSince(user1, kind, botB, before)).isZero();
        assertThat(reservations.spentSince(null, kind, botB, before)).isEqualTo(20L);
        assertThat(reservations.spentSince(null, kind, null, Instant.now().plusSeconds(60))).isZero();
    }
}
