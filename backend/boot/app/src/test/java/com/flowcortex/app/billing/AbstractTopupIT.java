package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import com.flowcortex.user.api.UserView;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Top-up orders against the running application with the simulation switched on, as a dev deployment has it.
 * The timed applier is off, so a notice that is applied was applied by the request that brought it.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
    "flowcortex.billing.vietqr-simulation.enabled=true",
    "flowcortex.billing.ledger.apply.enabled=false"})
@AutoConfigureTestRestTemplate
@ActiveProfiles("dev")
abstract class AbstractTopupIT extends AbstractWorkflowHttpIT {

    protected static final String TOPUPS = "/api/v1/billing/topups";
    protected static final String SMALL = "a1000000-0000-4000-8000-000000000009";
    protected static final String MEDIUM = "a1000000-0000-4000-8000-000000000010";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    protected JdbcTemplate jdbc;

    private final List<UUID> members = new ArrayList<>();
    private final Map<String, Member> owners = new ConcurrentHashMap<>();

    protected record Member(UUID id, String token) {
    }

    /** A member on a running Starter period, which a top-up needs. */
    protected Member member() {
        Member member = freeMember();
        givePlan(member, "basic");
        return member;
    }

    protected Member freeMember() {
        return signedIn(newUser("topup"));
    }

    /** The account as a member whose payments are removed after the test. */
    protected Member signedIn(UserView user) {
        members.add(user.id());
        return new Member(user.id(), loginAs(user));
    }

    /** A period stored directly: no payment and no credits stand behind it. */
    protected void givePlan(Member member, String tier) {
        Instant now = Instant.now();
        jdbc.update("INSERT INTO member_plan_period (id, user_id, tier_id, payment_id, started_at, ends_at, "
                + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), member.id(), tier, UUID.randomUUID(),
                Timestamp.from(now.minusSeconds(60)), Timestamp.from(now.plus(30, ChronoUnit.DAYS)),
                Timestamp.from(now));
    }

    protected ResponseEntity<String> openPlanRaw(Member member, Map<String, Object> body) {
        return post("/api/v1/billing/plan-orders", member.token(), body, String.class);
    }

    protected JsonNode openPlan(Member member, String planId) {
        return opened(member, openPlanRaw(member, Map.of("planId", planId)));
    }

    protected JsonNode opened(Member member, ResponseEntity<String> response) {
        JsonNode order = ok(response);
        owners.put(order.get("id").asString(), member);
        return order;
    }

    protected ResponseEntity<String> openRaw(Member member, Map<String, Object> body) {
        return post(TOPUPS, member.token(), body, String.class);
    }

    protected JsonNode open(Member member, String packageId) {
        JsonNode order = ok(openRaw(member, Map.of("packageId", packageId)));
        owners.put(order.get("id").asString(), member);
        return order;
    }

    protected JsonNode read(Member member, String orderId) {
        return ok(get(TOPUPS + "/" + orderId, member.token(), String.class));
    }

    protected ResponseEntity<String> simulateRaw(Member member, String orderId, String kind) {
        return post(TOPUPS + "/" + orderId + "/simulated-notices", member.token(), Map.of("kind", kind),
                String.class);
    }

    /** The order view after the notice, with its {@code outcome}. */
    protected JsonNode simulate(Member member, String orderId, String kind) {
        return ok(simulateRaw(member, orderId, kind));
    }

    protected static JsonNode json(ResponseEntity<String> response) {
        return JSON.readTree(response.getBody());
    }

    private static JsonNode ok(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.OK);
        return json(response);
    }

    protected Map<String, Object> row(String orderId) {
        return jdbc.queryForMap("SELECT * FROM payment_transaction WHERE id = ?", UUID.fromString(orderId));
    }

    protected long orders(Member member) {
        return jdbc.queryForObject("SELECT count(*) FROM payment_transaction WHERE user_id = ?", Long.class,
                member.id());
    }

    protected void runOut(String orderId) {
        jdbc.update("UPDATE payment_transaction SET expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), UUID.fromString(orderId));
    }

    /** Pays an order opened through {@link #open} with an exact simulated notice. */
    protected void pay(String orderId) {
        simulate(owners.get(orderId), orderId, "exact");
    }

    /** An exact notice for the order, accepted by the inbox and not yet applied. */
    protected static void storeExactNotice(PaymentWebhookEventRepository inbox, Map<String, Object> row) {
        String bankTransaction = UUID.randomUUID().toString();
        Instant paidAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        inbox.insertAccepted("vietqr", bankTransaction, new PaymentProviderEvent("1", "vietqr",
                        Kind.INBOUND_PAYMENT_CALLBACK, new Reference((String) row.get("order_ref"),
                                row.get("request_ref").toString(), bankTransaction),
                        "paid", null, (Long) row.get("amount_vnd"), paidAt, null, Instant.now()),
                "{}".getBytes(StandardCharsets.UTF_8), "127.0.0.1", Instant.now());
    }

    @AfterEach
    void removePayments() {
        for (UUID member : members) {
            String mine = "(SELECT id FROM payment_transaction WHERE user_id = ?)";
            jdbc.update("DELETE FROM payment_drift_record WHERE transaction_id IN " + mine, member);
            jdbc.update("DELETE FROM payment_reconciliation_schedule WHERE transaction_id IN " + mine, member);
            jdbc.update("DELETE FROM payment_webhook_event WHERE transaction_id IN " + mine, member);
            jdbc.update("DELETE FROM payment_transaction_event WHERE transaction_id IN " + mine, member);
            jdbc.update("DELETE FROM payment_review WHERE transaction_id IN " + mine, member);
            jdbc.update("DELETE FROM member_plan_period WHERE user_id = ?", member);
            jdbc.update("DELETE FROM plan_credit_grant WHERE user_id = ?", member);
            jdbc.update("DELETE FROM credit_ledger WHERE user_id = ? AND kind IN ('plan', 'expiry')", member);
            jdbc.update("DELETE FROM payment_transaction WHERE user_id = ?", member);
        }
        // A notice that matched no order, and one stored but never applied, belong to no payment.
        jdbc.update("DELETE FROM payment_webhook_event WHERE provider = 'vietqr' AND transaction_id IS NULL");
        members.clear();
        owners.clear();
    }
}
