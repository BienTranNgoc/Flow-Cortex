package com.flowcortex.app.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.CreditReservation;
import com.flowcortex.credit.api.CreditReservations;
import com.flowcortex.credit.application.PlanCredits;
import com.flowcortex.credit.domain.CreditAdjustment;
import com.flowcortex.credit.infrastructure.CreditAdjustmentRepository;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository;
import com.flowcortex.credit.infrastructure.CreditPurchaseRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The plan part of a wallet under every statement that moves it, and the credits of a started plan. */
@SpringBootTest(properties = "flowcortex.credits.enabled=true")
class PlanCreditsIT extends AbstractPostgresBootTest {

    @Autowired
    private PlanCredits plans;

    @Autowired
    private CreditAccounts accounts;

    @Autowired
    private CreditLedgerRepository ledger;

    @Autowired
    private CreditReservations reservations;

    @Autowired
    private CreditAdjustmentRepository adjustments;

    @Autowired
    private CreditPurchaseRepository purchases;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> users = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID user : users) {
            jdbc.update("DELETE FROM credit_adjustment WHERE user_id = ?", user);
            jdbc.update("DELETE FROM credit_purchase_reversal WHERE user_id = ?", user);
            jdbc.update("DELETE FROM credit_reservation WHERE user_id = ?", user);
            jdbc.update("DELETE FROM plan_credit_grant WHERE user_id = ?", user);
            jdbc.update("DELETE FROM credit_ledger WHERE user_id = ?", user);
            jdbc.update("DELETE FROM credit_wallet WHERE user_id = ?", user);
        }
        users.clear();
    }

    @Test
    void aChargeTakesPlanCreditFirstAndItsRefundReturnsBothParts() {
        UUID user = wallet(600, 100);
        UUID step = UUID.randomUUID();

        assertThat(charge(user, step, 150)).isEqualTo(1);
        assertParts(user, 450, 0);

        inTransaction(() -> ledger.refund(UUID.randomUUID(), step, (short) 1, Instant.now()));
        assertParts(user, 600, 100);
    }

    @Test
    void aReservationGivesBackWhatItDidNotUseToTheParts() {
        UUID user = wallet(600, 100);
        CreditReservation settled = reserve(user, 150);
        assertParts(user, 450, 0);

        reservations.settle(settled.id(), 60);
        assertParts(user, 540, 40);
        assertThat(jdbc.queryForObject("SELECT plan_amount FROM credit_ledger WHERE user_id = ?", Long.class, user))
                .isEqualTo(60);

        CreditReservation released = reserve(user, 150);
        assertParts(user, 390, 0);
        reservations.release(released.id());
        assertParts(user, 540, 40);
    }

    @Test
    void anAdminRemovalTakesPlanCreditFirstAndAnAdditionStaysOutsideIt() {
        UUID user = wallet(600, 100);

        assertThat(adjust(user, -150)).isTrue();
        assertParts(user, 450, 0);

        UUID other = wallet(600, 100);
        assertThat(adjust(other, 50)).isTrue();
        assertParts(other, 650, 100);
        assertThat(adjust(other, -651)).isFalse();
        assertParts(other, 650, 100);
    }

    @Test
    void aReversedPurchaseComesOutOfTheOtherCreditFirst() {
        UUID user = wallet(100, 100);
        UUID payment = UUID.randomUUID();
        inTransaction(() -> purchases.credit(payment, user, 500, Instant.now()));
        assertParts(user, 600, 100);
        jdbc.update("UPDATE credit_wallet SET balance = 520 WHERE user_id = ?", user);

        inTransaction(() -> purchases.reverse(payment, user, 500, Instant.now()));

        assertParts(user, 20, 20);
    }

    @Test
    void concurrentChargesNeverOverdrawEitherPart() {
        UUID user = wallet(500, 200);

        List<Integer> charged;
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            charged = IntStream.range(0, 8)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> charge(user, UUID.randomUUID(), 100), pool))
                    .toList().stream().map(CompletableFuture::join).toList();
        }

        assertThat(charged.stream().mapToInt(Integer::intValue).sum()).isEqualTo(5);
        assertParts(user, 0, 0);
        assertThat(jdbc.queryForObject("SELECT sum(plan_amount) FROM credit_ledger WHERE user_id = ?", Long.class,
                user)).isEqualTo(200);
    }

    @Test
    void aFirstPlanAddsItsCreditsAndRemovesLeftoversOfAnEarlierOne() {
        UUID user = wallet(6_000, 5_000);

        plans.grant(UUID.randomUUID(), user, 140_000, null);

        assertParts(user, 141_000, 140_000);
        assertThat(entries(user)).containsExactlyInAnyOrder("plan 140000", "expiry -5000");
    }

    @Test
    void expiredCreditLeavesTheGrantedTotalSoItDoesNotReadAsSpent() {
        UUID user = wallet(0, 0);
        plans.grant(UUID.randomUUID(), user, 5_000, null);

        plans.grant(UUID.randomUUID(), user, 140_000, null);

        assertParts(user, 140_000, 140_000);
        assertThat(accounts.granted(user)).isEqualTo(accounts.balance(user));
    }

    @Test
    void anUpgradeCarriesUnspentPlanCreditAndARepeatChangesNothing() {
        UUID user = wallet(0, 0);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        plans.grant(first, user, 140_000, null);
        jdbc.update("UPDATE credit_wallet SET balance = 40000, plan_balance = 30000 WHERE user_id = ?", user);

        plans.grant(second, user, 350_000, first);
        plans.grant(second, user, 350_000, first);

        assertParts(user, 390_000, 380_000);
        assertThat(plans.grantOf(user, second)).hasValueSatisfying(
                grant -> assertThat(grant.carried()).isEqualTo(30_000));
        assertThat(entries(user)).containsExactlyInAnyOrder("plan 140000", "plan 350000");
    }

    @Test
    void theCarryOverStopsAtTheNewPlansCredits() {
        UUID user = wallet(0, 0);
        UUID first = UUID.randomUUID();
        plans.grant(first, user, 350_000, null);

        plans.grant(UUID.randomUUID(), user, 100_000, first);

        assertParts(user, 200_000, 200_000);
        assertThat(entries(user)).contains("expiry -250000");
    }

    @Test
    void aSecondPlanProcessedFirstWaitsForTheFirst() {
        UUID user = wallet(0, 0);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertThatThrownBy(() -> plans.grant(second, user, 350_000, first))
                .isInstanceOf(IllegalStateException.class);
        assertParts(user, 0, 0);

        plans.grant(first, user, 140_000, null);
        plans.grant(second, user, 350_000, first);

        assertParts(user, 490_000, 490_000);
    }

    private UUID wallet(long balance, long plan) {
        UUID user = UUID.randomUUID();
        users.add(user);
        jdbc.update("INSERT INTO credit_wallet (user_id, balance, plan_balance) VALUES (?, ?, ?)", user, balance,
                plan);
        return user;
    }

    private int charge(UUID user, UUID step, long amount) {
        return inTransaction(() -> ledger.debit(UUID.randomUUID(), user, UUID.randomUUID(), step, (short) 1, amount,
                Instant.now()));
    }

    private CreditReservation reserve(UUID user, long amount) {
        return reservations.reserve(user, "teammate_turn", UUID.randomUUID(), null, amount);
    }

    private boolean adjust(UUID user, long amount) {
        CreditAdjustment adjustment = new CreditAdjustment(UUID.randomUUID(), user, UUID.randomUUID(), amount,
                "test", UUID.randomUUID(), Instant.now());
        return new TransactionTemplate(transactionManager).execute(status -> {
            adjustments.record(adjustment);
            boolean applied = adjustments.apply(adjustment);
            if (!applied) {
                status.setRollbackOnly();
            }
            return applied;
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private void assertParts(UUID user, long balance, long plan) {
        assertThat(jdbc.queryForMap("SELECT balance, plan_balance FROM credit_wallet WHERE user_id = ?", user))
                .containsEntry("balance", balance).containsEntry("plan_balance", plan);
    }

    private List<String> entries(UUID user) {
        return jdbc.queryForList("SELECT kind, amount FROM credit_ledger WHERE user_id = ?", user).stream()
                .map((Map<String, Object> row) -> row.get("kind") + " " + row.get("amount"))
                .toList();
    }
}
