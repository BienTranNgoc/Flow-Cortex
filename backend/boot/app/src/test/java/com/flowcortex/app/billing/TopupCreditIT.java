package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import com.flowcortex.credit.infrastructure.CreditLedgerRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** A paid top-up reaching the wallet, once. */
@TestPropertySource(properties = "flowcortex.credits.enabled=true")
class TopupCreditIT extends AbstractTopupIT {

    @Autowired
    private CreditLedgerRepository ledger;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LedgerApplier applier;

    @Autowired
    private PaymentWebhookEventRepository inbox;

    private final List<UUID> credited = new ArrayList<>();

    @AfterEach
    void removeTopups() {
        for (UUID member : credited) {
            jdbc.update("DELETE FROM credit_ledger WHERE user_id = ? AND kind = 'topup'", member);
        }
        credited.clear();
    }

    @Test
    void oneOrderIsCreditedOnceWhateverIsSentAgain() {
        Member member = shopper(40);
        String id = open(member, MEDIUM).get("id").asString();
        assertThat(status(member, id).get("credited").asBoolean()).isFalse();
        assertThat(status(member, id).get("balance").asLong()).isEqualTo(40);

        simulate(member, id, "short");
        assertThat(topups(member)).isEmpty();
        simulate(member, id, "exact");
        await(() -> !topups(member).isEmpty());
        simulate(member, id, "resend_last");
        simulate(member, id, "exact");
        settle(member);

        assertThat(topups(member)).singleElement().satisfies(entry -> assertThat(entry)
                .containsEntry("amount", 50_000L).containsEntry("source_kind", "payment")
                .containsEntry("source_id", UUID.fromString(id)));
        assertThat(balance(member)).isEqualTo(50_040);
        JsonNode status = status(member, id);
        assertThat(status.get("credited").asBoolean()).isTrue();
        assertThat(status.get("amount").asLong()).isEqualTo(50_000);
        assertThat(status.get("carriedOver").isNull()).isTrue();
        assertThat(status.get("balance").asLong()).isEqualTo(50_040);
    }

    @Test
    void theWalletIsCreatedWhenAbsentAndTheGrantedTotalIncludesTheTopUp() {
        Member member = shopper(0);
        settle(member);
        jdbc.update("DELETE FROM credit_wallet WHERE user_id = ?", member.id());
        long grantedBefore = credits(member).get("granted").asLong();
        String id = open(member, SMALL).get("id").asString();

        simulate(member, id, "exact");
        await(() -> !topups(member).isEmpty());

        assertThat(balance(member)).isEqualTo(10_000);
        assertThat(credits(member).get("granted").asLong()).isEqualTo(grantedBefore + 10_000);
    }

    @Test
    void aPaidPlanShowsInTheArrivalAnswerTheBalanceAndTheLedger() {
        Member member = freeMember();
        settle(member);
        long before = credits(member).get("balance").asLong();
        String id = openPlan(member, "basic").get("id").asString();

        pay(id);
        await(() -> status(member, id).get("credited").asBoolean());

        JsonNode arrival = status(member, id);
        assertThat(arrival.get("amount").asLong()).isEqualTo(140_000);
        assertThat(arrival.get("carriedOver").asLong()).isZero();
        assertThat(arrival.get("balance").asLong()).isEqualTo(before + 140_000);
        assertThat(credits(member).get("planBalance").asLong()).isEqualTo(140_000);
        JsonNode entries = json(get("/api/v1/credits/ledger?type=PLAN", member.token(), String.class)).get("items");
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).get("amount").asLong()).isEqualTo(140_000);
    }

    @Test
    void theSamePaidEventTwiceAtTheSameTimeCreditsOnce() {
        Member member = shopper(5);
        UUID payment = UUID.randomUUID();

        atTheSameTime(IntStream.range(0, 6)
                .<Runnable>mapToObj(i -> () -> publish(member, payment, "topup", "succeeded", 1_000L))
                .toList());
        settle(member);

        assertThat(topups(member)).hasSize(1);
        assertThat(balance(member)).isEqualTo(1_005);
    }

    @Test
    void theSameLedgerWriteFromManyThreadsCreditsOnce() {
        Member member = shopper(5);
        UUID payment = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        atTheSameTime(IntStream.range(0, 6)
                .<Runnable>mapToObj(i -> () -> transaction.executeWithoutResult(
                        tx -> ledger.topup(UUID.randomUUID(), member.id(), payment, 1_000, Instant.now())))
                .toList());

        assertThat(topups(member)).hasSize(1);
        assertThat(balance(member)).isEqualTo(1_005);
    }

    @Test
    void anOrderPaidLateIsCreditedOnce() {
        Member member = shopper(1);
        String id = open(member, SMALL).get("id").asString();
        runOut(id);

        simulate(member, id, "exact");

        assertCreditedOnce(member, id, 10_001);
    }

    @Test
    void aReplacedOrderPaidAfterwardsIsCreditedOnce() {
        Member member = shopper(1);
        String old = open(member, SMALL).get("id").asString();
        openRaw(member, Map.of("packageId", MEDIUM, "replaceOrderId", old));

        simulate(member, old, "exact");

        assertCreditedOnce(member, old, 10_001);
    }

    @Test
    void aNoticeStoredBeforeTheExpiryAndAppliedAfterItIsCreditedOnce() {
        Member member = shopper(1);
        String id = open(member, SMALL).get("id").asString();
        storeExactNotice(inbox, row(id));
        runOut(id);
        open(member, MEDIUM);
        assertThat(row(id)).containsEntry("status", "expired");

        applier.applyPending();

        assertCreditedOnce(member, id, 10_001);
    }

    @Test
    void anExpiredOrderAPlanPurchaseAndAnEventWithoutCreditsAddNothing() {
        Member member = shopper(7);

        publish(member, UUID.randomUUID(), "topup", "expired", 1_000L);
        publish(member, UUID.randomUUID(), "plan_purchase", "succeeded", 1_000L);
        publish(member, UUID.randomUUID(), "topup", "succeeded", null);
        settle(member);

        assertThat(topups(member)).isEmpty();
        assertThat(balance(member)).isEqualTo(7);
    }

    @Test
    void anotherMemberNeverLearnsThatAPaymentWasCredited() {
        Member owner = shopper(0);
        String id = open(owner, SMALL).get("id").asString();
        simulate(owner, id, "exact");
        await(() -> !topups(owner).isEmpty());
        Member other = shopper(3);

        JsonNode foreign = status(other, id);
        JsonNode unknown = status(other, UUID.randomUUID().toString());

        assertThat(foreign).isEqualTo(unknown);
        assertThat(foreign.get("credited").asBoolean()).isFalse();
        assertThat(foreign.get("amount").isNull()).isTrue();
        assertThat(foreign.get("balance").asLong()).isEqualTo(3);
        assertThat(get("/api/v1/credits/topups/" + id, null, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** A member whose signup grant has landed, holding exactly {@code balance}. */
    private Member shopper(long balance) {
        Member member = member();
        credited.add(member.id());
        settle(member);
        jdbc.update("INSERT INTO credit_wallet (user_id, balance) VALUES (?, ?) "
                + "ON CONFLICT (user_id) DO UPDATE SET balance = EXCLUDED.balance", member.id(), balance);
        return member;
    }

    private void publish(Member member, UUID payment, String kind, String status, Long credits) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> events.publishEvent(
                new PaymentStatusChangedEvent(payment, member.id(), kind, "topup:" + SMALL, 60_000, credits,
                        "pending", status, "query:test", Instant.now())));
    }

    /** Sends the last notice again and pays a second time before counting. */
    private void assertCreditedOnce(Member member, String orderId, long expectedBalance) {
        await(() -> !topups(member).isEmpty());
        simulate(member, orderId, "resend_last");
        simulate(member, orderId, "exact");
        settle(member);

        assertThat(topups(member)).singleElement().satisfies(
                entry -> assertThat(entry).containsEntry("source_id", UUID.fromString(orderId)));
        assertThat(balance(member)).isEqualTo(expectedBalance);
    }

    private static void atTheSameTime(List<Runnable> tasks) {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(tasks.size())) {
            List<CompletableFuture<Void>> running = tasks.stream()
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
    }

    private JsonNode status(Member member, String paymentId) {
        return json(get("/api/v1/credits/topups/" + paymentId, member.token(), String.class));
    }

    private JsonNode credits(Member member) {
        return json(get("/api/v1/credits/balance", member.token(), String.class));
    }

    private List<Map<String, Object>> topups(Member member) {
        return jdbc.queryForList("SELECT * FROM credit_ledger WHERE user_id = ? AND kind = 'topup'", member.id());
    }

    private long balance(Member member) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, member.id());
    }

    /** Waits until no listener still has an event naming the member to handle. */
    private void settle(Member member) {
        await(() -> jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE completion_date IS NULL "
                + "AND serialized_event LIKE ?", Long.class, "%" + member.id() + "%") == 0);
    }

    private static void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("waiting for a listener").isBefore(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
