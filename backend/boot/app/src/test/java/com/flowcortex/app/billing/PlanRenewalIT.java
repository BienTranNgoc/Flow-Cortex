package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.credit.application.PlanCreditReconcileJob;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** The next plan period, the end of a period and the skip of plan time. */
@TestPropertySource(properties = "flowcortex.credits.enabled=true")
class PlanRenewalIT extends AbstractTopupIT {

    private static final String PLAN = "/api/v1/billing/plan";
    private static final String SKIP = PLAN + "/simulated-time";
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private PlanCreditReconcileJob reconcile;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void theNextPeriodIsBoughtInTheLastDaysAndTakesOverAtTheEnd() {
        Member member = freeMember();
        pay(openPlan(member, "basic").get("id").asString());
        awaitGrants(member, 1);

        JsonNode early = refused(openNextRaw(member, "advanced"), "renewal_not_open");
        assertThat(early.get("opensAt").asString()).isEqualTo(plans(member).get("plan").get("renewalOpensAt")
                .asString());
        assertThat(orders(member)).isEqualTo(1);

        JsonNode skipped = skipped(member, "renewal_window");
        Instant endsAt = Instant.parse(skipped.get("plan").get("endsAt").asString());
        assertThat(Duration.between(Instant.now(), endsAt)).isBetween(Duration.ofDays(6), Duration.ofDays(7));
        refused(skip(member, "renewal_window"), "already_in_renewal_window");

        JsonNode order = opened(member, openNextRaw(member, "advanced"));
        assertThat(order.get("description").asString()).endsWith("(1 tháng, kỳ tiếp theo)");
        String id = order.get("id").asString();
        assertThat(row(id)).containsEntry("item_ref", "advanced:monthly-next");
        long before = planBalance(member);
        pay(id);

        JsonNode paid = read(member, id).get("plan");
        assertThat(paid.get("outcome").asString()).isEqualTo("scheduled");
        assertThat(Instant.parse(paid.get("startsAt").asString())).isEqualTo(endsAt);
        JsonNode detail = json(get("/api/v1/billing/transactions/" + id, member.token(), String.class));
        assertThat(detail.get("creditStatus").asString()).isEqualTo("scheduled");
        assertThat(Instant.parse(detail.get("planStartsAt").asString())).isEqualTo(endsAt);
        JsonNode listed = json(get("/api/v1/billing/transactions", member.token(), String.class)).get("data").get(0);
        assertThat(Instant.parse(listed.get("planStartsAt").asString())).isEqualTo(endsAt);
        JsonNode waiting = plans(member);
        assertThat(waiting.get("plan").get("planId").asString()).isEqualTo("basic");
        assertThat(waiting.get("next").get("planId").asString()).isEqualTo("advanced");
        assertThat(Instant.parse(waiting.get("next").get("endsAt").asString()))
                .isEqualTo(endsAt.atZone(VIETNAM).plusMonths(1).toInstant());
        assertThat(planBalance(member)).isEqualTo(before);
        refused(openNextRaw(member, "basic"), "next_plan_waiting");
        refused(openPlanRaw(member, Map.of("planId", "professional")), "next_plan_waiting");

        long other = balance(member) - planBalance(member);
        JsonNode after = skipped(member, "period_end");
        awaitGrants(member, 2);

        assertThat(after.get("plan").get("planId").asString()).isEqualTo("advanced");
        assertThat(after.get("plan").get("boughtAhead").asBoolean()).isTrue();
        assertThat(after.get("next").isNull()).isTrue();
        assertThat(after.get("ended").isNull()).isTrue();
        assertThat(planBalance(member)).isEqualTo(350_000);
        assertThat(balance(member) - planBalance(member)).isEqualTo(other);
        assertThat(json(get("/api/v1/credits/topups/" + after.get("plan").get("paymentId").asString(),
                member.token(), String.class)).get("expired").asLong()).isEqualTo(before);
    }

    @Test
    void withoutANextPlanTheLeftOverIsRemovedAndRemovedAgainWhenCreditsReturn() {
        Member member = freeMember();
        pay(openPlan(member, "basic").get("id").asString());
        awaitGrants(member, 1);
        long other = balance(member) - planBalance(member);
        Member bystander = freeMember();
        givePlan(bystander, "basic");
        JsonNode bystanderPlan = plans(bystander);

        JsonNode after = skipped(member, "period_end");
        await().atMost(Duration.ofSeconds(20)).until(() -> planBalance(member) == 0);

        assertThat(plans(bystander)).isEqualTo(bystanderPlan);
        assertThat(balance(member)).isEqualTo(other);
        assertThat(after.get("plan").isNull()).isTrue();
        String period = after.get("ended").get("periodId").asString();
        assertThat(lastExpiry(member).get("periodId").asString()).isEqualTo(period);
        assertThat(lastExpiry(member).get("amount").asLong()).isEqualTo(140_000);
        refused(openNextRaw(member, "basic"), "no_running_plan");
        refused(skip(member, "period_end"), "no_running_plan");

        // As a failed run gives them back: 100 plan credits and 50 bought ones.
        jdbc.update("UPDATE credit_wallet SET balance = balance + 150, plan_balance = 100 WHERE user_id = ?",
                member.id());
        reconcile.run();
        reconcile.run();

        assertThat(planBalance(member)).isZero();
        assertThat(balance(member)).isEqualTo(other + 50);
        assertThat(lastExpiry(member).get("amount").asLong()).isEqualTo(140_100);
        assertThat(ledgerSum(member, "expiry")).isEqualTo(-140_100);

        jdbc.update("UPDATE member_plan_period SET started_at = started_at - INTERVAL '31 days', "
                + "ends_at = ends_at - INTERVAL '31 days' WHERE user_id = ?", member.id());
        assertThat(plans(member).get("ended").isNull()).isTrue();
    }

    @Test
    void aGrantsRemovalAndTheEndsRemovalOfTheSamePaymentBothStay() {
        Member member = freeMember();
        jdbc.update("INSERT INTO credit_wallet (user_id, balance, plan_balance) VALUES (?, 5000, 5000) "
                + "ON CONFLICT (user_id) DO UPDATE SET balance = credit_wallet.balance + 5000, plan_balance = 5000",
                member.id());
        String id = openPlan(member, "basic").get("id").asString();
        pay(id);
        awaitGrants(member, 1);

        skipped(member, "period_end");
        await().atMost(Duration.ofSeconds(20)).until(() -> planBalance(member) == 0);

        assertThat(ledgerSum(member, "expiry")).isEqualTo(-145_000);
    }

    @Test
    void aRenewedPeriodNeverCreditedIsGrantedAfterTheOneItFollows() {
        Member member = freeMember();
        String first = openPlan(member, "basic").get("id").asString();
        String second = opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", first)))
                .get("id").asString();
        Instant now = Instant.now();
        storedPeriod(member, "basic", first, now.minus(Duration.ofDays(31)), now.minus(Duration.ofDays(1)));
        storedPeriod(member, "advanced", second, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(29)));

        twice(reconcile::run);

        assertThat(planBalance(member)).isEqualTo(350_000);
        assertThat(ledgerSum(member, "plan")).isEqualTo(490_000);
        assertThat(ledgerSum(member, "expiry")).isEqualTo(-140_000);
    }

    @Test
    void aPeriodThatStartedAndEndedUncreditedIsGrantedAndRemoved() {
        Member member = freeMember();
        String id = openPlan(member, "basic").get("id").asString();
        Instant now = Instant.now();
        storedPeriod(member, "basic", id, now.minus(Duration.ofDays(31)), now.minus(Duration.ofDays(1)));

        reconcile.run();

        assertThat(planBalance(member)).isZero();
        assertThat(ledgerSum(member, "plan")).isEqualTo(140_000);
        assertThat(ledgerSum(member, "expiry")).isEqualTo(-140_000);
    }

    @Test
    void aRemovalAtTheSameMomentAsAPurchaseLeavesTheNewPlansCredits() {
        Member member = freeMember();
        givePlan(member, "basic");
        jdbc.update("UPDATE member_plan_period SET started_at = now() - INTERVAL '40 days', "
                + "ends_at = now() - INTERVAL '9 days' WHERE user_id = ?", member.id());
        jdbc.update("INSERT INTO credit_wallet (user_id, balance, plan_balance) VALUES (?, 8000, 8000) "
                + "ON CONFLICT (user_id) DO UPDATE SET balance = credit_wallet.balance + 8000, plan_balance = 8000",
                member.id());
        String id = openPlan(member, "basic").get("id").asString();

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture.allOf(CompletableFuture.runAsync(reconcile::run, pool),
                    CompletableFuture.runAsync(() -> pay(id), pool)).join();
        }
        awaitGrants(member, 1);

        assertThat(planBalance(member)).isEqualTo(140_000);
        assertThat(ledgerSum(member, "expiry")).isEqualTo(-8_000);
    }

    @Test
    void aNextPeriodOrderPaidAfterTheEndStartsAtThePayment() {
        Member member = freeMember();
        givePlan(member, "advanced");
        skipped(member, "renewal_window");
        String id = opened(member, openNextRaw(member, "basic")).get("id").asString();
        skipped(member, "period_end");

        pay(id);

        assertThat(read(member, id).get("plan").get("outcome").asString()).isEqualTo("active");
        assertThat(plans(member).get("plan").get("planId").asString()).isEqualTo("basic");
    }

    @Test
    void twoNextOrdersPaidAtTheSameTimeBookOnePeriodAndHoldTheOther() {
        Member member = freeMember();
        String basic = openPlan(member, "basic").get("id").asString();
        String advanced = opened(member, openPlanRaw(member, Map.of("planId", "advanced", "replaceOrderId", basic)))
                .get("id").asString();
        givePlan(member, "basic");

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture.allOf(
                    CompletableFuture.runAsync(() -> paid(member, basic, "basic:monthly-next"), pool),
                    CompletableFuture.runAsync(() -> paid(member, advanced, "advanced:monthly-next"), pool)).join();
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM member_plan_period WHERE user_id = ?", Long.class,
                member.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_review WHERE transaction_id IN (?, ?)",
                Long.class, UUID.fromString(basic), UUID.fromString(advanced))).isEqualTo(1);
    }

    /** What the ledger publishes when a payment is paid, in a transaction of its own. */
    private void paid(Member member, String orderId, String itemRef) {
        Map<String, Object> order = row(orderId);
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> events.publishEvent(
                new PaymentStatusChangedEvent(UUID.fromString(orderId), member.id(), "plan_purchase", itemRef,
                        (Long) order.get("amount_vnd"), (Long) order.get("credits"), "pending", "succeeded",
                        "query:test", Instant.now())));
    }

    private void storedPeriod(Member member, String tier, String orderId, Instant startedAt, Instant endsAt) {
        jdbc.update("INSERT INTO member_plan_period (id, user_id, tier_id, payment_id, started_at, ends_at, "
                + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), member.id(), tier,
                UUID.fromString(orderId), Timestamp.from(startedAt), Timestamp.from(endsAt),
                Timestamp.from(startedAt.minus(Duration.ofDays(1))));
    }

    private static void twice(Runnable task) {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            CompletableFuture.allOf(CompletableFuture.runAsync(task, pool), CompletableFuture.runAsync(task, pool))
                    .join();
        }
    }

    private ResponseEntity<String> openNextRaw(Member member, String planId) {
        return openPlanRaw(member, Map.of("planId", planId, "forNextPeriod", true));
    }

    private ResponseEntity<String> skip(Member member, String to) {
        return post(SKIP, member.token(), Map.of("to", to), String.class);
    }

    private JsonNode skipped(Member member, String to) {
        ResponseEntity<String> response = skip(member, to);
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    private static JsonNode refused(ResponseEntity<String> response, String code) {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode problem = json(response);
        assertThat(problem.get("code").asString()).isEqualTo(code);
        return problem;
    }

    private JsonNode plans(Member member) {
        return json(get(PLAN, member.token(), String.class));
    }

    private JsonNode lastExpiry(Member member) {
        return json(get("/api/v1/credits/balance", member.token(), String.class)).get("lastPlanExpiry");
    }

    private long balance(Member member) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, member.id());
    }

    private long planBalance(Member member) {
        return jdbc.queryForObject("SELECT plan_balance FROM credit_wallet WHERE user_id = ?", Long.class,
                member.id());
    }

    private long ledgerSum(Member member, String kind) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM credit_ledger "
                + "WHERE user_id = ? AND kind = ?", Long.class, member.id(), kind);
    }

    private void awaitGrants(Member member, long grants) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM plan_credit_grant WHERE user_id = ?", Long.class, member.id()) == grants);
    }
}
