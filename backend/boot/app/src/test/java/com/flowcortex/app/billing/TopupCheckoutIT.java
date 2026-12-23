package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.billing.api.PaymentStatusChangedEvent;
import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.reconcile.AgeingReconcileJob;
import com.flowcortex.billing.testgateway.TestGateway;
import com.flowcortex.billing.webhook.PaymentWebhookIngest;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.application.CreditPurchases;
import com.flowcortex.credit.application.PaidTopupReconcileJob;
import com.flowcortex.jobs.infrastructure.FailedPublicationResubmitter;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Top-up end to end over HTTP on the test gateway: order, answer, credit. The applier's own schedule is off, so a
 * test decides when an accepted answer is applied.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.billing.checkout.enabled=true",
        "flowcortex.billing.test-gateway.enabled=true",
        "flowcortex.billing.ledger.apply.enabled=false",
        "flowcortex.billing.reconcile.ageing.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
class TopupCheckoutIT extends AbstractWorkflowHttpIT {

    private static final String CHECKOUT = "/api/v1/billing/checkout/topups";
    private static final String ORDERS = "/api/v1/billing/checkout/orders/";
    private static final String REVIEWS = "/api/v1/admin/payment-reviews";
    private static final String SMALL = "a1000000-0000-4000-8000-000000000009";
    private static final String MEDIUM = "a1000000-0000-4000-8000-000000000010";
    private static final long SMALL_PRICE = 60_000;
    private static final long SMALL_CREDITS = 10_000;
    private static final String LISTENER = "com.flowcortex.credit.application.PaidTopupListener.on("
            + PaymentStatusChangedEvent.class.getName() + ")";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LedgerApplier applier;

    @Autowired
    private TestGateway gateway;

    @Autowired
    private PaymentWebhookIngest ingest;

    @Autowired
    private CreditPurchases purchases;

    @Autowired
    private CreditAccounts creditAccounts;

    @Autowired
    private PaidTopupReconcileJob creditReconcile;

    @Autowired
    private AgeingReconcileJob paymentReconcile;

    @Autowired
    private FailedPublicationResubmitter resubmitter;

    @Test
    void aPaidOrderAddsItsCreditOnceAndTheHistoryShowsIt() {
        UserView member = memberWithBalance(100);
        String token = loginAs(member);

        JsonNode order = open(token, SMALL, UUID.randomUUID()).getBody();
        String ref = order.get("orderRef").asString();
        assertThat(order.get("state").asString()).isEqualTo("WAITING");
        assertThat(order.get("amountVnd").asLong()).isEqualTo(SMALL_PRICE);
        assertThat(order.get("credits").asLong()).isEqualTo(SMALL_CREDITS);
        assertThat(order.get("testPayment").asBoolean()).isTrue();
        assertThat(order.get("payUrl").asString()).isEqualTo("/billing/test-gateway/" + ref);

        assertThat(answer(token, ref, "PAY").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(state(token, ref)).as("the answer is accepted, not applied yet").isEqualTo("WAITING");
        applier.applyPending();
        awaitBalance(member, 100 + SMALL_CREDITS);

        JsonNode paid = read(token, ref);
        assertThat(paid.get("state").asString()).isEqualTo("PAID");
        assertThat(paid.get("credited").asBoolean()).isTrue();
        assertThat(paid.path("payUrl").isString()).isFalse();
        assertThat(creditAccounts.granted(member.id())).isEqualTo(1000 + SMALL_CREDITS);

        JsonNode history = get("/api/v1/billing/transactions", token, JsonNode.class).getBody().get("data");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).get("status").asString()).isEqualTo("succeeded");
        assertThat(history.get(0).get("description").asString()).isEqualTo("Nạp 10.000 credit");
        JsonNode detail = detail(token, ref);
        assertThat(detail.get("credits").asLong()).isEqualTo(SMALL_CREDITS);
        assertThat(detail.get("creditStatus").asString()).isEqualTo("added");
        assertThat(detail.get("simulated").asBoolean()).as("simulated marks a VietQR order only").isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE source_id = ?", Long.class,
                transaction(ref))).as("the VietQR listener adds nothing for a checkout order").isEqualTo(1);
        JsonNode ledger = get("/api/v1/credits/ledger?type=PURCHASE", token, JsonNode.class).getBody().get("items");
        assertThat(ledger).hasSize(1);
        assertThat(ledger.get(0).get("amount").asLong()).isEqualTo(SMALL_CREDITS);
    }

    @Test
    void twoAnswersForOnePaymentAtOnceAddTheCreditOnce() throws Exception {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);

        List<HttpStatus> pressed = together(
                () -> HttpStatus.valueOf(answer(token, ref, "PAY").getStatusCode().value()),
                () -> HttpStatus.valueOf(answer(token, ref, "PAY").getStatusCode().value()));
        assertThat(pressed).containsOnly(HttpStatus.OK);
        assertThat(accepted(ref)).as("one message id is accepted once").isEqualTo(1);

        List<HttpStatus> delivered = together(
                () -> deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID),
                () -> deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID));
        assertThat(delivered).containsOnly(HttpStatus.NO_CONTENT);
        assertThat(accepted(ref)).isEqualTo(3);
        together(() -> {
            applier.applyPending();
            return true;
        }, () -> {
            applier.applyPending();
            return true;
        });

        awaitBalance(member, SMALL_CREDITS);
        assertThat(purchaseRows(ref)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_transaction_event WHERE transaction_id = ? "
                + "AND to_status = 'succeeded'", Long.class, transaction(ref))).isEqualTo(1);
    }

    @Test
    void settlingOnePaymentFromSeveralThreadsAddsTheCreditOnce() throws Exception {
        UserView member = memberWithBalance(0);
        String ref = paidWithoutCredit(member);
        UUID payment = transaction(ref);

        assertThat(together(() -> purchases.settle(payment), () -> purchases.settle(payment),
                () -> purchases.settle(payment))).containsOnly(true);

        assertThat(balance(member)).isEqualTo(SMALL_CREDITS);
        assertThat(purchaseRows(ref)).isEqualTo(1);
    }

    @Test
    void anEventLeftBehindByARestartIsReplayedAndASecondReplayChangesNothing() {
        UserView member = memberWithBalance(0);
        String ref = paidWithoutCredit(member);

        replay(member, ref);
        awaitBalance(member, SMALL_CREDITS);
        awaitNoPublication(ref);
        replay(member, ref);
        awaitNoPublication(ref);

        assertThat(balance(member)).isEqualTo(SMALL_CREDITS);
        assertThat(purchaseRows(ref)).isEqualTo(1);
    }

    @Test
    void theReconcileJobCompletesAPaidOrderWithoutCredit() {
        UserView member = memberWithBalance(5);
        String ref = paidWithoutCredit(member);
        assertThat(read(loginAs(member), ref).get("credited").asBoolean()).isFalse();

        creditReconcile.run();
        creditReconcile.run();

        assertThat(balance(member)).isEqualTo(5 + SMALL_CREDITS);
        assertThat(purchaseRows(ref)).isEqualTo(1);
        assertThat(read(loginAs(member), ref).get("credited").asBoolean()).isTrue();
    }

    @Test
    void aReversalTakesAtMostTheBalanceAndRecordsTheShortfallOnce() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        answer(token, ref, "PAY");
        applier.applyPending();
        awaitBalance(member, SMALL_CREDITS);
        jdbc.update("UPDATE credit_wallet SET balance = 4000 WHERE user_id = ?", member.id());

        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.REFUNDED);
        applier.applyPending();
        awaitBalance(member, 0);
        await().atMost(Duration.ofSeconds(10)).until(() -> read(token, ref).get("credited").asBoolean());
        purchases.settle(transaction(ref));

        assertThat(balance(member)).isZero();
        assertThat(read(token, ref).get("state").asString()).isEqualTo("REFUNDED");
        assertThat(detail(token, ref).get("creditStatus").asString()).isEqualTo("taken_back");
        assertThat(detail(token, ref).get("timeline").get(2).get("kind").asString()).isEqualTo("refunded");
        assertThat(jdbc.queryForMap("SELECT credits, taken, shortfall FROM credit_purchase_reversal "
                + "WHERE payment_id = ?", transaction(ref))).containsEntry("credits", SMALL_CREDITS)
                .containsEntry("taken", 4000L).containsEntry("shortfall", 6000L);
        JsonNode reversal = get("/api/v1/credits/ledger?type=REVERSAL", token, JsonNode.class).getBody().get("items");
        assertThat(reversal).hasSize(1);
        assertThat(reversal.get(0).get("amount").asLong()).isEqualTo(-4000);
    }

    @Test
    void aFailedOrCancelledPaymentAddsNothingAndAnotherAttemptOpensANewOrder() {
        UserView member = memberWithBalance(7);
        String token = loginAs(member);

        String failed = openRef(token, SMALL);
        answer(token, failed, "FAIL");
        applier.applyPending();
        assertThat(state(token, failed)).isEqualTo("FAILED");

        String cancelled = openRef(token, SMALL);
        assertThat(cancelled).isNotEqualTo(failed);
        answer(token, cancelled, "CANCEL");
        applier.applyPending();
        assertThat(state(token, cancelled)).isEqualTo("CANCELLED");

        ResponseEntity<JsonNode> late = answer(token, cancelled, "PAY");
        assertThat(late.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(late.getBody().get("code").asString()).isEqualTo("checkout_order_closed");
        creditReconcile.run();
        assertThat(balance(member)).isEqualTo(7);
    }

    @Test
    void anAnswerForAnotherAmountOrWithABadSignatureMovesNothing() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);

        assertThat(deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE - 1, TestGateway.PAID))
                .isEqualTo(HttpStatus.NO_CONTENT);
        byte[] forged = new String(gateway.signedAnswer(ref, UUID.randomUUID().toString(), SMALL_PRICE,
                TestGateway.FAILED), java.nio.charset.StandardCharsets.UTF_8).replace("\"failed\"", "\"paid\"")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(ingest.handle(TestGateway.KEY, forged, "test", Instant.now())).isEqualTo(HttpStatus.UNAUTHORIZED);
        applier.applyPending();

        assertThat(accepted(ref)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_webhook_event WHERE provider = 'test' "
                + "AND reason = 'amount_mismatch' AND convert_from(raw_payload, 'UTF8') LIKE ?", Long.class,
                "%" + ref + "%")).isEqualTo(1);
        assertThat(state(token, ref)).isEqualTo("WAITING");
        assertThat(balance(member)).isZero();
    }

    @Test
    void anotherMembersOrderIsNotFoundOnEveryRoute() {
        String ref = openRef(loginAs(memberWithBalance(0)), SMALL);
        String stranger = loginAs(memberWithBalance(0));

        for (ResponseEntity<JsonNode> refused : List.of(get(ORDERS + ref, stranger, JsonNode.class),
                answer(stranger, ref, "PAY"), get(ORDERS + "fc_nope", stranger, JsonNode.class))) {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(refused.getBody().get("code").asString()).isEqualTo("checkout_order_not_found");
        }
        assertThat(accepted(ref)).isZero();
        assertThat(get(ORDERS + ref, null, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(open(null, SMALL, UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void oneOpenOrderPerMemberAndPackageHoweverManyAttempts() throws Exception {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);

        List<String> refs = together(() -> openRef(token, SMALL), () -> openRef(token, SMALL),
                () -> openRef(token, SMALL));

        assertThat(refs).allMatch(refs.get(0)::equals);
        assertThat(orderCount(member)).isEqualTo(1);
        assertThat(openRef(token, MEDIUM)).isNotEqualTo(refs.get(0));

        UUID key = UUID.randomUUID();
        answer(token, refs.get(0), "FAIL");
        applier.applyPending();
        String next = open(token, SMALL, key).getBody().get("orderRef").asString();
        assertThat(next).isNotEqualTo(refs.get(0));
        assertThat(open(token, SMALL, key).getBody().get("orderRef").asString()).isEqualTo(next);
        ResponseEntity<JsonNode> reused = open(token, MEDIUM, key);
        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(reused.getBody().get("code").asString()).isEqualTo("idempotency_key_reused");
    }

    @Test
    void thePriceIsNeverTakenFromTheRequestAndAnUnknownPackageOpensNothing() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);

        ResponseEntity<JsonNode> cheap = post(CHECKOUT, token, Map.of("packageId", SMALL, "idempotencyKey",
                UUID.randomUUID(), "amountVnd", 1000, "credits", 9_999_999), JsonNode.class);
        if (cheap.getStatusCode() == HttpStatus.OK) {
            assertThat(cheap.getBody().get("amountVnd").asLong()).isEqualTo(SMALL_PRICE);
            assertThat(cheap.getBody().get("credits").asLong()).isEqualTo(SMALL_CREDITS);
        } else {
            assertThat(cheap.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }

        ResponseEntity<JsonNode> unknown = open(token, UUID.randomUUID().toString(), UUID.randomUUID());
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(unknown.getBody().get("code").asString()).isEqualTo("topup_package_not_found");
        assertThat(post(CHECKOUT, token, Map.of("packageId", SMALL), JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void anUnpaidOrderExpiresAndTheReconcilerClosesItsPayment() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        jdbc.update("UPDATE payment_transaction SET created_at = now() - interval '16 minutes' WHERE id = ?",
                transaction(ref));
        jdbc.update("UPDATE payment_checkout_order SET created_at = now() - interval '16 minutes', "
                + "expires_at = now() - interval '1 minute' WHERE transaction_id = ?", transaction(ref));

        assertThat(state(token, ref)).isEqualTo("EXPIRED");
        assertThat(answer(token, ref, "PAY").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        paymentReconcile.run();

        assertThat(jdbc.queryForObject("SELECT status FROM payment_transaction WHERE id = ?", String.class,
                transaction(ref))).isEqualTo("expired");
        assertThat(state(token, ref)).isEqualTo("EXPIRED");
        assertThat(openRef(token, SMALL)).isNotEqualTo(ref);
    }

    @Test
    void aRepricedOrderCanNoLongerBePaidAndMoneyThatStillArrivesWaitsForAPerson() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String old = openRef(token, SMALL);

        String next = whileRepriced(() -> openRef(token, SMALL));

        assertThat(next).isNotEqualTo(old);
        assertThat(state(token, old)).isEqualTo("EXPIRED");
        assertThat(answer(token, old, "PAY").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // The provider's own page was still open, so the payer paid there.
        deliver(old, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID);
        answer(token, next, "PAY");
        applier.applyPending();
        awaitBalance(member, SMALL_CREDITS);
        jdbc.update("UPDATE payment_transaction SET updated_at = now() - interval '10 minutes' WHERE order_ref = ?",
                old);
        creditReconcile.run();

        assertThat(balance(member)).as("only the new order is credited").isEqualTo(SMALL_CREDITS);
        assertThat(purchaseRows(old)).isZero();
        assertThat(state(token, old)).isEqualTo("HELD");
        assertThat(detail(token, old).get("creditStatus").asString()).isEqualTo("held");
        assertThat(reviews(old)).containsExactly("paid_after_close");
    }

    @Test
    void anOrderWhoseAnswerIsStillToBeAppliedIsContinuedWhenThePriceChanges() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        answer(token, ref, "PAY");

        assertThat(whileRepriced(() -> openRef(token, SMALL))).isEqualTo(ref);
        applier.applyPending();

        awaitBalance(member, SMALL_CREDITS);
        assertThat(reviews(ref)).isEmpty();
    }

    @Test
    void aPaidOrderReplacedByTheNextPurchaseKeepsItsCredit() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = paidWithoutCredit(member);

        assertThat(openRef(token, SMALL)).isNotEqualTo(ref);
        creditReconcile.run();

        assertThat(balance(member)).isEqualTo(SMALL_CREDITS);
        assertThat(state(token, ref)).isEqualTo("PAID");
    }

    @Test
    void aPartialRefundChangesNoCreditAndAnAdminFindsIt() {
        UserView admin = newUser("reviewer");
        UserView member = userService.createUser(admin.id(), uniqueEmail("partial"), "password123", "Partial",
                "MEMBER");
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        answer(token, ref, "PAY");
        applier.applyPending();
        await().atMost(Duration.ofSeconds(15)).until(() -> read(token, ref).get("credited").asBoolean());
        long before = balance(member);

        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, "partially_refunded");
        applier.applyPending();
        await().atMost(Duration.ofSeconds(15)).until(() -> read(token, ref).get("credited").asBoolean());

        assertThat(balance(member)).isEqualTo(before);
        assertThat(reviews(ref)).containsExactly("partial_refund");
        ResponseEntity<JsonNode> listed = get(REVIEWS, loginAs(admin), JsonNode.class);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode newest = listed.getBody().get("items").get(0);
        assertThat(newest.get("orderRef").asString()).isEqualTo(ref);
        assertThat(newest.get("reason").asString()).isEqualTo("partial_refund");
        assertThat(newest.get("userId").asString()).isEqualTo(member.id().toString());
        assertThat(newest.get("status").asString()).isEqualTo("partially_refunded");
        assertThat(get(REVIEWS, token, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(REVIEWS, null, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aPaymentWhoseRefundArrivedFirstIsHeldAndNeverCredited() {
        UserView member = memberWithBalance(3);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        String refund = UUID.randomUUID().toString();
        deliver(ref, refund, SMALL_PRICE, TestGateway.REFUNDED);
        deliver(ref, refund, SMALL_PRICE, TestGateway.REFUNDED);
        applier.applyPending();
        assertThat(reviews(ref)).containsExactly("refund_before_payment");

        String paid = UUID.randomUUID().toString();
        deliver(ref, paid, SMALL_PRICE, TestGateway.PAID);
        applier.applyPending();
        assertNeverCredited(member, 3, ref);
        assertThat(state(token, ref)).isEqualTo("HELD");
        assertThat(detail(token, ref).get("creditStatus").asString()).isEqualTo("held");

        deliver(ref, paid, SMALL_PRICE, TestGateway.PAID);
        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID);
        applier.applyPending();
        assertNeverCredited(member, 3, ref);
        assertThat(reviews(ref)).as("the payment does not erase the record")
                .containsExactly("refund_before_payment");
    }

    @Test
    void aHeldOrderRefundedLaterTakesNoCreditBack() {
        UserView member = memberWithBalance(3);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        whileRepriced(() -> openRef(token, SMALL));
        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID);
        applier.applyPending();
        assertThat(state(token, ref)).isEqualTo("HELD");

        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.REFUNDED);
        applier.applyPending();

        assertNeverCredited(member, 3, ref);
        assertThat(state(token, ref)).isEqualTo("HELD_REFUNDED");
        assertThat(detail(token, ref).path("creditStatus").isString()).isFalse();
    }

    @Test
    void lateMoneyForAFailedOrderIsShownAsHeldToTheMember() {
        UserView member = memberWithBalance(4);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        answer(token, ref, "FAIL");
        applier.applyPending();
        assertThat(state(token, ref)).isEqualTo("FAILED");

        deliver(ref, UUID.randomUUID().toString(), SMALL_PRICE, TestGateway.PAID);
        applier.applyPending();

        assertThat(reviews(ref)).containsExactly("paid_after_close");
        assertThat(state(token, ref)).isEqualTo("HELD");
        assertThat(detail(token, ref).get("creditStatus").asString()).isEqualTo("held");
        assertNeverCredited(member, 4, ref);
    }

    @Test
    void eachPartialRefundLeavesItsOwnRecordWithItsAmount() {
        UserView member = memberWithBalance(0);
        String token = loginAs(member);
        String ref = openRef(token, SMALL);
        answer(token, ref, "PAY");
        applier.applyPending();
        awaitBalance(member, SMALL_CREDITS);

        String first = UUID.randomUUID().toString();
        deliver(ref, first, 20_000, "partially_refunded");
        deliver(ref, first, 20_000, "partially_refunded");
        deliver(ref, UUID.randomUUID().toString(), 10_000, "partially_refunded");
        applier.applyPending();

        assertThat(jdbc.queryForList("SELECT stated_amount_vnd FROM payment_review WHERE transaction_id = ? "
                + "AND reason = 'partial_refund'", Long.class, transaction(ref)))
                .containsExactlyInAnyOrder(20_000L, 10_000L);
        assertThat(balance(member)).isEqualTo(SMALL_CREDITS);
    }

    /** Every way credit is added: the event's listener, the credit reconcile job and a direct settlement. */
    private void assertNeverCredited(UserView member, long balance, String ref) {
        jdbc.update("UPDATE payment_transaction SET updated_at = now() - interval '10 minutes' WHERE order_ref = ?",
                ref);
        creditReconcile.run();
        replay(member, ref);
        awaitNoPublication(ref);
        purchases.settle(transaction(ref));
        assertThat(balance(member)).isEqualTo(balance);
        assertThat(purchaseRows(ref)).isZero();
    }

    @Test
    void theEleventhAttemptInAMinuteIsRefused() {
        String token = loginAs(memberWithBalance(0));
        for (int i = 0; i < 10; i++) {
            assertThat(open(token, SMALL, UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        // The JDK client returns a 429 as is; the default one would sleep through Retry-After and try again.
        TestRestTemplate client = new TestRestTemplate(new RestTemplateBuilder()
                .requestFactoryBuilder(ClientHttpRequestFactoryBuilder.jdk()).rootUri(restTemplate.getRootUri()));
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<JsonNode> refused = client.exchange(CHECKOUT, HttpMethod.POST, new HttpEntity<>(
                Map.of("packageId", SMALL, "idempotencyKey", UUID.randomUUID()), headers), JsonNode.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(refused.getHeaders().getFirst("Retry-After")).isNotBlank();
    }

    /** Runs with the small package at another price, then puts the price back. */
    private String whileRepriced(Supplier<String> action) {
        jdbc.update("UPDATE topup_package SET price_vnd = ? WHERE id = ?::uuid", SMALL_PRICE + 10_000, SMALL);
        try {
            return action.get();
        } finally {
            jdbc.update("UPDATE topup_package SET price_vnd = ? WHERE id = ?::uuid", SMALL_PRICE, SMALL);
        }
    }

    private List<String> reviews(String ref) {
        return jdbc.queryForList("SELECT reason FROM payment_review WHERE transaction_id = ?", String.class,
                transaction(ref));
    }

    private ResponseEntity<JsonNode> open(String token, String packageId, UUID key) {
        return post(CHECKOUT, token, Map.of("packageId", packageId, "idempotencyKey", key), JsonNode.class);
    }

    private String openRef(String token, String packageId) {
        ResponseEntity<JsonNode> opened = open(token, packageId, UUID.randomUUID());
        assertThat(opened.getStatusCode()).as("%s", opened.getBody()).isEqualTo(HttpStatus.OK);
        return opened.getBody().get("orderRef").asString();
    }

    private ResponseEntity<JsonNode> answer(String token, String ref, String choice) {
        return post("/api/v1/billing/test-gateway/orders/" + ref + "/answer", token, Map.of("choice", choice),
                JsonNode.class);
    }

    private HttpStatus deliver(String ref, String messageId, long amount, String code) {
        return ingest.handle(TestGateway.KEY, gateway.signedAnswer(ref, messageId, amount, code), "test",
                Instant.now());
    }

    private JsonNode read(String token, String ref) {
        return get(ORDERS + ref, token, JsonNode.class).getBody();
    }

    private JsonNode detail(String token, String ref) {
        return get("/api/v1/billing/transactions/" + transaction(ref), token, JsonNode.class).getBody();
    }

    private String state(String token, String ref) {
        return read(token, ref).get("state").asString();
    }

    /** A paid order whose event was lost: the payment moved and nothing was published. */
    private String paidWithoutCredit(UserView member) {
        String ref = openRef(loginAs(member), SMALL);
        jdbc.update("UPDATE payment_transaction SET status = 'succeeded', succeeded_at = now(), "
                + "updated_at = now() - interval '10 minutes', base_amount_vnd = amount_vnd, tax_amount_vnd = 0, "
                + "tax_rate_bps = 0, tax_rate_id = (SELECT id FROM vat_rate LIMIT 1), tax_inclusive = true "
                + "WHERE order_ref = ?", ref);
        return ref;
    }

    /** What a restart between payment and credit leaves: the event's publication, failed, for the resubmitter. */
    private void replay(UserView member, String ref) {
        PaymentStatusChangedEvent event = new PaymentStatusChangedEvent(transaction(ref), member.id(), "topup",
                SMALL, SMALL_PRICE, null, "pending", "succeeded", ref, Instant.now());
        jdbc.update("INSERT INTO event_publication (id, listener_id, event_type, serialized_event, "
                + "publication_date, status, completion_attempts) VALUES (?, ?, ?, ?, ?, 'FAILED', 1)",
                UUID.randomUUID(), LISTENER, PaymentStatusChangedEvent.class.getName(),
                JsonMapper.builder().build().writeValueAsString(event),
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(5))));
        resubmitter.run();
    }

    private void awaitNoPublication(String ref) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.queryForObject("SELECT count(*) "
                + "FROM event_publication WHERE serialized_event LIKE ?", Long.class, "%" + ref + "%") == 0);
    }

    private UUID transaction(String ref) {
        return jdbc.queryForObject("SELECT id FROM payment_transaction WHERE order_ref = ?", UUID.class, ref);
    }

    private long accepted(String ref) {
        return jdbc.queryForObject("SELECT count(*) FROM payment_webhook_event WHERE disposition = 'accepted' "
                + "AND event -> 'reference' ->> 'operationRef' = ?", Long.class, ref);
    }

    private long purchaseRows(String ref) {
        return jdbc.queryForObject("SELECT count(*) FROM credit_ledger WHERE kind = 'purchase' AND source_id = ?",
                Long.class, transaction(ref));
    }

    private long orderCount(UserView member) {
        return jdbc.queryForObject("SELECT count(*) FROM payment_transaction WHERE user_id = ?", Long.class,
                member.id());
    }

    private UserView memberWithBalance(long balance) {
        UserView user = newUser("topup");
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class, user.id()) == 1);
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, user.id());
        return user;
    }

    private long balance(UserView user) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, user.id());
    }

    private void awaitBalance(UserView user, long expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(balance(user)).isEqualTo(expected));
    }

    @SafeVarargs
    private static <T> List<T> together(Callable<T>... calls) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(calls.length);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> call : calls) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return call.call();
                }));
            }
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
