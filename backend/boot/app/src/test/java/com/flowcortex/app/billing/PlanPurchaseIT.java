package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.credit.application.PlanCreditReconcileJob;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Buying and upgrading a monthly plan, with charging for runs switched off as the profile has it. */
class PlanPurchaseIT extends AbstractTopupIT {

    private static final String PLAN = "/api/v1/billing/plan";
    private static final String TRANSACTIONS = "/api/v1/billing/transactions";

    @Autowired
    private PlanCreditReconcileJob reconcile;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Map<String, Object> campaign;

    @BeforeEach
    void startTheSale() {
        campaign = jdbc.queryForMap("SELECT starts_at, ends_at FROM price_campaign WHERE slug = 'hs2026'");
        sale(Instant.now().minus(Duration.ofDays(1)), Instant.now().plus(Duration.ofDays(1)));
    }

    @AfterEach
    void restoreTheSale() {
        jdbc.update("UPDATE price_campaign SET starts_at = ?, ends_at = ? WHERE slug = 'hs2026'",
                campaign.get("starts_at"), campaign.get("ends_at"));
    }

    @Test
    void aPlanOrderTakesTheSalePriceAndCreditsFromTheCatalogue() {
        Member member = freeMember();

        JsonNode order = openPlan(member, "basic");

        assertThat(order.get("kind").asString()).isEqualTo("plan_purchase");
        assertThat(order.get("packageId").isNull()).isTrue();
        assertThat(order.get("amount").asLong()).isEqualTo(449_000);
        assertThat(order.get("credits").asLong()).isEqualTo(140_000);
        assertThat(order.get("description").asString()).isEqualTo("Gói Cơ bản (1 tháng)");
        assertThat(order.get("plan").get("planId").asString()).isEqualTo("basic");
        assertThat(order.get("plan").get("outcome").asString()).isEqualTo("waiting");
        assertThat(order.get("plan").get("endsAt").isNull()).isTrue();
        assertThat(Duration.between(Instant.parse(order.get("serverTime").asString()),
                Instant.parse(order.get("expiresAt").asString())))
                .isBetween(Duration.ofMinutes(14), Duration.ofMinutes(15));
        assertThat(row(order.get("id").asString())).containsEntry("item_ref", "basic:monthly")
                .containsEntry("kind", "plan_purchase");
    }

    @Test
    void anOpenOrderKeepsItsPriceWhenTheSaleEnds() {
        Member member = freeMember();
        String id = openPlan(member, "basic").get("id").asString();

        sale(Instant.now().minus(Duration.ofDays(2)), Instant.now().minus(Duration.ofDays(1)));

        assertThat(read(member, id).get("amount").asLong()).isEqualTo(449_000);
        assertThat(openPlan(member, "basic").get("id").asString()).isEqualTo(id);
        assertThat(openPlan(freeMember(), "basic").get("amount").asLong()).isEqualTo(799_000);
    }

    @Test
    void theNextPeriodIsItsOwnItemAtThePriceOfTheDayAndStartsOnce() {
        Member member = freeMember();
        givePlan(member, "basic");
        jdbc.update("UPDATE member_plan_period SET ends_at = now() + INTERVAL '3 days' WHERE user_id = ?",
                member.id());
        String upgrade = openPlan(member, "advanced").get("id").asString();

        ResponseEntity<String> refused = openPlanRaw(member, Map.of("planId", "advanced", "forNextPeriod", true));
        assertThat(json(refused).get("code").asString()).isEqualTo("open_order_exists");

        sale(Instant.now().minus(Duration.ofDays(2)), Instant.now().minus(Duration.ofDays(1)));
        JsonNode next = opened(member, openPlanRaw(member,
                Map.of("planId", "basic", "forNextPeriod", true, "replaceOrderId", upgrade)));
        assertThat(next.get("amount").asLong()).isEqualTo(799_000);

        String id = next.get("id").asString();
        pay(id);
        simulate(member, id, "resend_last");
        simulate(member, id, "exact");

        assertThat(periods(member)).hasSize(2);
        assertThat(periods(member).getLast().get("started_at")).isEqualTo(periods(member).getFirst().get("ends_at"));
    }

    @Test
    void freeAndUnknownPlansAreNotFoundAndStoreNothing() {
        Member member = freeMember();

        for (String planId : List.of("free", "nope")) {
            ResponseEntity<String> response = openPlanRaw(member, Map.of("planId", planId));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(json(response).get("code").asString()).isEqualTo("plan_not_found");
        }
        assertThat(orders(member)).isZero();
    }

    @Test
    void theRunningPlanAndLowerOnesAreRefusedUntilThePeriodEnds() {
        Member member = freeMember();
        givePlan(member, "advanced");

        for (Map.Entry<String, String> refused : Map.of("advanced", "plan_already_active",
                "basic", "plan_change_not_allowed").entrySet()) {
            ResponseEntity<String> response = openPlanRaw(member, Map.of("planId", refused.getKey()));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(json(response).get("code").asString()).isEqualTo(refused.getValue());
            assertThat(json(response).get("planId").asString()).isEqualTo("advanced");
            assertThat(json(response).get("endsAt").asString()).isNotBlank();
            assertThat(json(response).get("renewalOpensAt").asString()).isNotBlank();
        }
        assertThat(orders(member)).isZero();

        endPeriods(member);

        assertThat(openPlan(member, "basic").get("status").asString()).isEqualTo("pending");
        assertThat(runningPlan(member).isNull()).isTrue();
    }

    @Test
    void onlyOneOrderIsOpenAcrossPlansAndTopUps() {
        Member member = member();
        String topup = open(member, SMALL).get("id").asString();

        ResponseEntity<String> refused = openPlanRaw(member, Map.of("planId", "advanced"));

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(refused).get("code").asString()).isEqualTo("open_order_exists");
        assertThat(json(refused).get("orderId").asString()).isEqualTo(topup);

        opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", topup)));

        assertThat(row(topup)).containsEntry("status", "expired");
        assertThat(orders(member)).isEqualTo(2);
    }

    @Test
    void aPaidOrderStartsOnePlanForOneMonthAndAddsItsCreditsOnce() {
        Member member = freeMember();
        String id = openPlan(member, "basic").get("id").asString();

        pay(id);
        simulate(member, id, "resend_last");
        simulate(member, id, "exact");
        awaitGrants(member, 1);

        assertThat(periods(member)).singleElement().satisfies(period -> {
            Instant started = ((Timestamp) period.get("started_at")).toInstant();
            assertThat(((Timestamp) period.get("ends_at")).toInstant()).isEqualTo(
                    started.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).plusMonths(1).toInstant());
        });
        assertThat(planBalance(member)).isEqualTo(140_000);
        JsonNode order = read(member, id);
        assertThat(order.get("plan").get("outcome").asString()).isEqualTo("active");
        assertThat(runningPlan(member).get("planId").asString()).isEqualTo("basic");
        assertThat(runningPlan(member).get("endsAt")).isEqualTo(order.get("plan").get("endsAt"));
    }

    @Test
    void anUpgradeEndsTheRunningPeriodAndCarriesUnspentPlanCredit() {
        Member member = freeMember();
        pay(openPlan(member, "basic").get("id").asString());
        awaitGrants(member, 1);
        jdbc.update("UPDATE credit_wallet SET balance = balance - 110000, plan_balance = 30000 WHERE user_id = ?",
                member.id());
        JsonNode upgrade = openPlan(member, "advanced");

        pay(upgrade.get("id").asString());
        awaitGrants(member, 2);

        assertThat(upgrade.get("amount").asLong()).isEqualTo(1_099_000);
        assertThat(runningPlan(member).get("planId").asString()).isEqualTo("advanced");
        assertThat(periods(member)).hasSize(2);
        assertThat(periods(member).getFirst().get("ended_early_at")).isNotNull();
        assertThat(planBalance(member)).isEqualTo(380_000);
    }

    @Test
    void aSecondLatePaymentWhileAPlanWaitsIsKeptForAPersonAndChangesNothing() {
        Member member = freeMember();
        String old = openPlan(member, "basic").get("id").asString();
        String upgrade = opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", old)))
                .get("id").asString();
        String later = opened(member, openPlanRaw(member, Map.of("planId", "basic", "replaceOrderId", upgrade)))
                .get("id").asString();
        pay(upgrade);
        awaitGrants(member, 1);
        long plan = planBalance(member);

        // The first late payment becomes the next period, so the second no longer fits.
        pay(later);
        assertThat(read(member, later).get("plan").get("outcome").asString()).isEqualTo("scheduled");
        pay(old);

        assertThat(row(old)).containsEntry("status", "succeeded");
        assertThat(read(member, old).get("plan").get("outcome").asString()).isEqualTo("held");
        assertThat(periods(member)).hasSize(2);
        assertThat(periods(member).getLast().get("started_at")).isEqualTo(periods(member).getFirst().get("ends_at"));
        assertThat(planBalance(member)).isEqualTo(plan);
        assertThat(jdbc.queryForList("SELECT reason FROM payment_review WHERE transaction_id = ?", String.class,
                UUID.fromString(old))).containsExactly("plan_not_applicable");
        JsonNode detail = json(get(TRANSACTIONS + "/" + old, member.token(), String.class));
        assertThat(detail.get("creditStatus").asString()).isEqualTo("held");
        assertThat(detail.get("credits").isNull()).isTrue();
        assertThat(detail.get("description").asString()).isEqualTo("Gói Cơ bản (1 tháng)");
        for (JsonNode listed : json(get(TRANSACTIONS, member.token(), String.class)).get("data")) {
            assertThat(listed.get("credits").isNull()).isEqualTo(listed.get("id").asString().equals(old));
        }
        JsonNode review = json(get("/api/v1/admin/payment-reviews", loginAs(newUser("reviewer")), String.class))
                .get("items").get(0);
        assertThat(review.get("orderRef").asString()).isEqualTo(row(old).get("order_ref"));
        assertThat(review.get("reason").asString()).isEqualTo("plan_not_applicable");
        assertThat(review.get("userId").asString()).isEqualTo(member.id().toString());
        assertThat(review.get("credits").asLong()).isEqualTo(140_000);
    }

    @Test
    void anExpiredOrderPaidLateStartsThePlanWhenNoneRuns() {
        Member member = freeMember();
        String id = openPlan(member, "basic").get("id").asString();
        runOut(id);

        pay(id);

        assertThat(read(member, id).get("plan").get("outcome").asString()).isEqualTo("active");
        assertThat(periods(member)).hasSize(1);
    }

    /**
     * Each settlement runs in its own transaction, and the first stays open while the second runs: without the
     * member's lock the second would not see the first period and would start another one beside it.
     */
    @Test
    void twoPlanPaymentsAtOnceLeaveOneRunningPlan() {
        Member member = freeMember();
        String basic = openPlan(member, "basic").get("id").asString();
        String advanced = opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", basic)))
                .get("id").asString();
        CountDownLatch firstSettled = new CountDownLatch(1);
        CountDownLatch secondDone = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture<Void> first = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(tx -> {
                paid(member, basic, "basic:monthly");
                firstSettled.countDown();
                // Times out while the second waits on the lock; ends at once when nothing made it wait.
                waitFor(secondDone, Duration.ofSeconds(3));
            }), pool);
            CompletableFuture<Void> second = CompletableFuture.runAsync(() -> {
                waitFor(firstSettled, Duration.ofSeconds(20));
                transaction.executeWithoutResult(tx -> paid(member, advanced, "advanced:monthly"));
                secondDone.countDown();
            }, pool);
            first.join();
            second.join();
        }

        assertThat(periods(member)).hasSize(2);
        assertThat(periods(member)).filteredOn(period -> period.get("ended_early_at") == null)
                .singleElement().satisfies(period -> assertThat(period).containsEntry("tier_id", "advanced"));
    }

    @Test
    void aPeriodWithoutItsCreditsIsCreditedByTheReconcileJobOnce() {
        Member member = freeMember();
        String id = openPlan(member, "basic").get("id").asString();
        storedPeriod(member, "basic", id, null, false);

        reconcile.run();
        reconcile.run();

        assertThat(planBalance(member)).isEqualTo(140_000);
        assertThat(planEntries(member)).containsExactly(140_000L);
        assertThat(periods(member).getFirst().get("credited_at")).isNotNull();
    }

    @Test
    void anUpgradeWaitingForALostGrantIsCreditedAfterItInOnePass() {
        Member member = freeMember();
        String basic = openPlan(member, "basic").get("id").asString();
        String advanced = opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", basic)))
                .get("id").asString();
        storedPeriod(member, "basic", basic, null, true);
        storedPeriod(member, "advanced", advanced, basic, false);

        reconcile.run();

        assertThat(planEntries(member)).containsExactly(140_000L, 350_000L);
        assertThat(planBalance(member)).isEqualTo(490_000);
    }

    @Test
    void aCreditedPeriodIsLeftAlone() {
        Member member = freeMember();
        pay(openPlan(member, "basic").get("id").asString());
        awaitGrants(member, 1);
        jdbc.update("UPDATE member_plan_period SET started_at = ? WHERE user_id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofHours(1))), member.id());

        reconcile.run();

        assertThat(periods(member).getFirst().get("credited_at")).isNotNull();
        assertThat(planEntries(member)).containsExactly(140_000L);
        assertThat(planBalance(member)).isEqualTo(140_000);
    }

    @Test
    void aTierNoLongerSoldCannotBeOrderedButItsHolderStillBuysOnlyHigherOnes() {
        Member holder = freeMember();
        givePlan(holder, "advanced");
        try {
            jdbc.update("UPDATE pricing_tier SET is_active = false WHERE id = 'advanced'");

            ResponseEntity<String> gone = openPlanRaw(freeMember(), Map.of("planId", "advanced"));
            ResponseEntity<String> lower = openPlanRaw(holder, Map.of("planId", "basic"));

            assertThat(gone.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(json(gone).get("code").asString()).isEqualTo("plan_not_found");
            assertThat(json(lower).get("code").asString()).isEqualTo("plan_change_not_allowed");
            assertThat(runningPlan(holder).get("planId").asString()).isEqualTo("advanced");
            assertThat(openPlan(holder, "professional").get("status").asString()).isEqualTo("pending");
        } finally {
            jdbc.update("UPDATE pricing_tier SET is_active = true WHERE id = 'advanced'");
        }
    }

    /** What the ledger publishes when a payment is paid, inside the caller's transaction. */
    private void paid(Member member, String orderId, String itemRef) {
        Map<String, Object> order = row(orderId);
        events.publishEvent(new PaymentStatusChangedEvent(UUID.fromString(orderId), member.id(), "plan_purchase",
                itemRef, (Long) order.get("amount_vnd"), (Long) order.get("credits"), "pending", "succeeded",
                "query:test", Instant.now()));
    }

    /** A period that started an hour ago and was never announced, as when its event was given up. */
    private void storedPeriod(Member member, String tier, String orderId, String previousOrderId,
            boolean endedEarly) {
        Instant started = Instant.now().minus(Duration.ofHours(endedEarly ? 2 : 1));
        jdbc.update("INSERT INTO member_plan_period (id, user_id, tier_id, payment_id, previous_payment_id, "
                + "started_at, ends_at, ended_early_at, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), member.id(), tier, UUID.fromString(orderId),
                previousOrderId == null ? null : UUID.fromString(previousOrderId), Timestamp.from(started),
                Timestamp.from(started.plus(Duration.ofDays(30))),
                endedEarly ? Timestamp.from(started.plus(Duration.ofHours(1))) : null, Timestamp.from(started));
    }

    private static void waitFor(CountDownLatch latch, Duration atMost) {
        try {
            latch.await(atMost.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Long> planEntries(Member member) {
        return jdbc.queryForList("SELECT amount FROM credit_ledger WHERE user_id = ? AND kind = 'plan' "
                + "ORDER BY created_at", Long.class, member.id());
    }

    @Test
    void anotherMemberSeesNeitherThePlanOrderNorThePlan() {
        Member owner = freeMember();
        String id = openPlan(owner, "basic").get("id").asString();
        pay(id);
        Member other = freeMember();

        assertThat(get(TOPUPS + "/" + id, other.token(), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(runningPlan(other).isNull()).isTrue();
        assertThat(get(PLAN, null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aTopUpNeedsARunningPlanButAnOrderOpenedDuringOneIsStillCredited() {
        Member free = freeMember();
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        endPeriods(member);

        for (Member without : List.of(free, member)) {
            ResponseEntity<String> refused = openRaw(without, Map.of("packageId", MEDIUM));

            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(json(refused).get("code").asString()).isEqualTo("topup_requires_active_plan");
        }
        assertThat(orders(free)).isZero();
        assertThat(orders(member)).isEqualTo(1);

        pay(id);

        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM credit_ledger WHERE source_id = ? AND kind = 'topup'", Long.class,
                UUID.fromString(id)) == 1);
        jdbc.update("DELETE FROM credit_ledger WHERE user_id = ? AND kind = 'topup'", member.id());
    }

    private void sale(Instant from, Instant to) {
        jdbc.update("UPDATE price_campaign SET starts_at = ?, ends_at = ? WHERE slug = 'hs2026'",
                Timestamp.from(from), Timestamp.from(to));
    }

    private void endPeriods(Member member) {
        jdbc.update("UPDATE member_plan_period SET started_at = ?, ends_at = ? WHERE user_id = ?",
                Timestamp.from(Instant.now().minus(Duration.ofDays(40))),
                Timestamp.from(Instant.now().minus(Duration.ofDays(9))), member.id());
    }

    private JsonNode runningPlan(Member member) {
        return json(get(PLAN, member.token(), String.class)).get("plan");
    }

    private List<Map<String, Object>> periods(Member member) {
        return jdbc.queryForList("SELECT * FROM member_plan_period WHERE user_id = ? ORDER BY started_at",
                member.id());
    }

    private long planBalance(Member member) {
        return jdbc.queryForObject("SELECT plan_balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id());
    }

    private void awaitGrants(Member member, long grants) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM plan_credit_grant WHERE user_id = ?", Long.class, member.id()) == grants);
    }
}
