package com.flowcortex.app.credit;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.credit.api.CreditReservations;
import com.flowcortex.credit.api.InsufficientCreditsException;
import com.flowcortex.user.api.UserView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** A member reading their own ledger, and an admin adding or removing credit, over HTTP with credits on. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.credits.enabled=true",
        "flowcortex.credits.adjustment-limit=500",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class CreditLedgerAdjustmentIT extends AbstractWorkflowHttpIT {

    private static final String PASSWORD = "password123";
    private static final String LEDGER = "/api/v1/credits/ledger";
    private static final Instant DAY = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CreditAccounts creditAccounts;

    @Autowired
    private CreditReservations reservations;

    @Test
    void aMemberReadsOnlyTheirOwnEntriesNewestFirstWithTheRunOfEachCharge() {
        UserView member = memberWithBalance("ledger", 1000);
        UserView other = memberWithBalance("ledger-other", 1000);
        clearLedger(member);
        UUID run = UUID.randomUUID();
        UUID cvCheck = UUID.randomUUID();
        row(member, "grant", 1000, null, null, DAY);
        row(member, "debit", 30, run, UUID.randomUUID(), DAY.plusSeconds(1));
        row(member, "refund", 30, run, UUID.randomUUID(), DAY.plusSeconds(2));
        row(member, "debit", 5, cvCheck, cvCheck, DAY.plusSeconds(3));
        row(other, "debit", 999, UUID.randomUUID(), UUID.randomUUID(), DAY.plusSeconds(4));

        JsonNode items = get(LEDGER, loginAs(member), JsonNode.class).getBody().get("items");

        assertThat(texts(items, "type")).containsExactly("CHARGE", "REFUND", "CHARGE", "GIFT");
        assertThat(amounts(items)).containsExactly(-5L, 30L, -30L, 1000L);
        assertThat(items.get(0).path("runId").isString()).as("a CV check is not a workflow run").isFalse();
        assertThat(items.get(1).get("runId").asString()).isEqualTo(run.toString());
        assertThat(items.get(2).get("runId").asString()).isEqualTo(run.toString());
    }

    @Test
    void theLedgerFiltersByTypeAndPeriodAndPagesThroughEntriesOfOneInstant() {
        UserView member = memberWithBalance("pages", 1000);
        clearLedger(member);
        for (int i = 0; i < 5; i++) {
            row(member, "debit", i + 1L, UUID.randomUUID(), UUID.randomUUID(), DAY);
        }
        row(member, "grant", 100, null, null, DAY.plus(Duration.ofDays(1)));
        String token = loginAs(member);

        assertThat(amounts(items(LEDGER + "?type=GIFT", token))).containsExactly(100L);
        assertThat(items(LEDGER + "?from=2026-12-01T00:00:00Z&to=2026-12-02T00:00:00Z", token)).hasSize(5);
        assertThat(amounts(items(LEDGER + "?from=2026-12-02T00:00:00Z", token))).containsExactly(100L);

        List<Long> seen = new ArrayList<>();
        String cursor = "";
        for (int page = 0; page < 3; page++) {
            JsonNode body = get(LEDGER + "?type=CHARGE&limit=2" + cursor, token, JsonNode.class).getBody();
            seen.addAll(amounts(body.get("items")));
            cursor = "&cursor=" + body.path("nextCursor").asString("");
        }
        assertThat(cursor).isEqualTo("&cursor=");
        assertThat(seen).containsExactlyInAnyOrder(-1L, -2L, -3L, -4L, -5L);
    }

    @Test
    void aBadLedgerQueryIs400AndASignedOutCaller401() {
        String token = loginAs(memberWithBalance("badquery", 0));

        for (Map.Entry<String, String> bad : Map.of("cursor=zzz", "cursor", "type=LOAN", "type", "limit=101", "limit",
                "from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z", "from",
                "from=-9999-01-01T00:00:00Z", "from", "to=-9999-01-01T00:00:00Z", "to").entrySet()) {
            ResponseEntity<JsonNode> response = get(LEDGER + "?" + bad.getKey(), token, JsonNode.class);
            assertThat(response.getStatusCode()).as(bad.getKey()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getBody().get("errors").has(bad.getValue())).as(bad.getKey()).isTrue();
        }
        assertThat(get(LEDGER, null, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void anAdjustmentMovesTheWalletAndTheMemberSeesItWithoutTheAdminOrTheReason() {
        UserView admin = newUser("adjuster");
        UserView member = memberOf(admin, "adjusted", 100);
        String token = loginAs(admin);

        ResponseEntity<JsonNode> added = adjust(token, member, 50, "goodwill for a slow run", UUID.randomUUID());
        ResponseEntity<JsonNode> removed = adjust(token, member, -120, "granted twice", UUID.randomUUID());

        assertThat(added.getStatusCode()).as("%s", added.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(added.getBody().get("balance").asLong()).isEqualTo(150);
        assertThat(removed.getBody().get("balance").asLong()).isEqualTo(30);
        assertThat(balance(member)).isEqualTo(30);

        ResponseEntity<String> own = get(LEDGER + "?type=ADJUSTMENT", loginAs(member), String.class);
        assertThat(own.getBody()).contains("-120", "50").doesNotContain(admin.id().toString(), admin.email(),
                "goodwill", "granted twice", "reason", "actor");

        JsonNode staffView = items(path(member) + "/ledger?type=ADJUSTMENT", token);
        assertThat(amounts(staffView)).containsExactly(-120L, 50L);
        assertThat(texts(staffView, "reason")).containsExactly("granted twice", "goodwill for a slow run");
        assertThat(texts(staffView, "actorEmail")).containsOnly(admin.email());

        Map<String, Object> record = jdbc.queryForMap("SELECT a.actor_id, a.user_id, a.amount, l.amount AS moved "
                + "FROM credit_adjustment a JOIN credit_ledger l ON l.id = a.id WHERE a.reason = 'granted twice' "
                + "AND a.user_id = ?", member.id());
        assertThat(record).containsEntry("actor_id", admin.id()).containsEntry("amount", -120L)
                .containsEntry("moved", -120L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_event WHERE action = 'user.adjust_credit' "
                + "AND status = 'success' AND resource_id = ? AND actor_user_id = ?", Long.class,
                member.id().toString(), admin.id())).isEqualTo(2);
    }

    @Test
    void grantedTotalsCountAdjustmentsAndSpendAndRunChargesDoNot() {
        UserView admin = newUser("readers");
        UserView member = memberOf(admin, "readers-member", 1000);
        UUID run = UUID.randomUUID();
        UUID step = UUID.randomUUID();
        Instant since = Instant.now().minusSeconds(60);
        assertThat(creditAccounts.debitForStep(member.id(), run, step, (short) 1, "fail")).isTrue();
        long charged = creditAccounts.chargedForRun(run);
        reservations.settle(reservations.reserve(member.id(), "teammate_turn", UUID.randomUUID(), null, 9).id(), 9);
        String token = loginAs(admin);

        adjust(token, member, 300, "add", UUID.randomUUID());
        adjust(token, member, -100, "remove", UUID.randomUUID());

        assertThat(charged).isPositive();
        assertThat(creditAccounts.granted(member.id())).isEqualTo(1200);
        assertThat(creditAccounts.balance(member.id())).isEqualTo(1200 - charged - 9);
        assertThat(creditAccounts.chargedForRun(run)).isEqualTo(charged);
        assertThat(creditAccounts.chargedForRuns(List.of(run))).containsExactly(Map.entry(run, charged));
        assertThat(creditAccounts.chargedForRunSteps(run)).containsExactly(Map.entry(step, charged));
        assertThat(creditAccounts.chargedForRunsOf(member.id(), since)).containsExactly(Map.entry(run, charged));
        assertThat(reservations.spentSince(member.id(), "teammate_turn", null, since)).isEqualTo(9);
        creditAccounts.refundStep(run, step, (short) 1, null);
        assertThat(creditAccounts.granted(member.id())).isEqualTo(1200);
        assertThat(jdbc.queryForObject("SELECT sum(CASE WHEN kind = 'debit' THEN -amount ELSE amount END) "
                + "FROM credit_ledger WHERE user_id = ?", Long.class, member.id())).isEqualTo(balance(member));
    }

    @Test
    void aRepeatedRequestMovesTheWalletOnceAndAReusedKeyIsAConflict() {
        UserView admin = newUser("repeat");
        UserView member = memberOf(admin, "repeat-member", 100);
        String token = loginAs(admin);
        UUID key = UUID.randomUUID();

        JsonNode first = adjust(token, member, 40, "once", key).getBody();
        ResponseEntity<JsonNode> again = post(path(member) + "/adjustments", token, body(40, "once", key, null),
                JsonNode.class);
        ResponseEntity<JsonNode> other = adjust(token, member, 41, "once", key);

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(again.getBody().get("id")).isEqualTo(first.get("id"));
        assertThat(other.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(other.getBody().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(balance(member)).isEqualTo(140);
        assertThat(adjustmentCount(member)).isEqualTo(1);
    }

    @Test
    void twoConcurrentRemovalsNeverTakeTheWalletBelowZero() throws Exception {
        UserView admin = newUser("race");
        UserView member = memberOf(admin, "race-member", 100);
        String token = loginAs(admin);
        String proofA = proof(token);
        String proofB = proof(token);

        List<ResponseEntity<JsonNode>> answers = together(
                () -> post(path(member) + "/adjustments", token, body(-70, "a", UUID.randomUUID(), proofA),
                        JsonNode.class),
                () -> post(path(member) + "/adjustments", token, body(-70, "b", UUID.randomUUID(), proofB),
                        JsonNode.class));

        assertThat(answers).extracting(ResponseEntity::getStatusCode)
                .containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.UNPROCESSABLE_CONTENT);
        ResponseEntity<JsonNode> refused = answers.stream()
                .filter(answer -> answer.getStatusCode() != HttpStatus.OK).findFirst().orElseThrow();
        assertThat(refused.getBody().get("code").asString()).isEqualTo("CREDIT_ADJUSTMENT_BELOW_ZERO");
        assertThat(balance(member)).isEqualTo(30);
        assertThat(adjustmentCount(member)).as("the refused one leaves no record").isEqualTo(1);
    }

    @Test
    void aRemovalRacingAChargeLeavesOnlyOneOfThem() throws Exception {
        UserView admin = newUser("charge-race");
        UserView member = memberOf(admin, "charge-race-member", 0);
        long price = creditAccounts.estimate(List.of("fail"));
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", price, member.id());
        String token = loginAs(admin);
        String proof = proof(token);

        List<Boolean> done = together(
                () -> creditAccounts.debitForStep(member.id(), UUID.randomUUID(), UUID.randomUUID(), (short) 1, "fail"),
                () -> post(path(member) + "/adjustments", token, body(-price, "race", UUID.randomUUID(), proof),
                        JsonNode.class).getStatusCode() == HttpStatus.OK);

        assertThat(done).containsExactlyInAnyOrder(true, false);
        assertThat(balance(member)).isZero();
    }

    @Test
    void twoConcurrentRequestsWithOneKeyMoveTheWalletOnce() throws Exception {
        UserView admin = newUser("same-key");
        UserView member = memberOf(admin, "same-key-member", 100);
        String token = loginAs(admin);
        UUID key = UUID.randomUUID();
        String proofA = proof(token);
        String proofB = proof(token);

        List<ResponseEntity<JsonNode>> answers = together(
                () -> post(path(member) + "/adjustments", token, body(25, "same", key, proofA), JsonNode.class),
                () -> post(path(member) + "/adjustments", token, body(25, "same", key, proofB), JsonNode.class));

        assertThat(answers).extracting(ResponseEntity::getStatusCode).containsOnly(HttpStatus.OK);
        assertThat(answers.get(0).getBody().get("id")).isEqualTo(answers.get(1).getBody().get("id"));
        assertThat(balance(member)).isEqualTo(125);
    }

    @Test
    void anotherMembersCursorReadsOnlyTheCallersOwnEntries() {
        UserView member = memberWithBalance("cursor-own", 0);
        UserView other = memberWithBalance("cursor-other", 0);
        clearLedger(member);
        clearLedger(other);
        row(member, "debit", 1, UUID.randomUUID(), UUID.randomUUID(), DAY);
        for (int i = 0; i < 2; i++) {
            row(other, "debit", 900 + i, UUID.randomUUID(), UUID.randomUUID(), DAY.plusSeconds(60 + i));
        }
        String foreign = get(LEDGER + "?limit=1", loginAs(other), JsonNode.class).getBody().get("nextCursor")
                .asString();

        assertThat(amounts(items(LEDGER + "?cursor=" + foreign, loginAs(member)))).containsExactly(-1L);
    }

    @Test
    void aMemberWithoutAWalletGetsOneWithTheFirstAdditionAndHoldsNothingToRemove() {
        UserView admin = newUser("no-wallet");
        UserView member = memberOf(admin, "no-wallet-member", 0);
        jdbc.update("DELETE FROM credit_wallet WHERE user_id = ?", member.id());
        String token = loginAs(admin);

        assertThat(get(path(member), token, JsonNode.class).getBody().get("balance").asLong()).isZero();
        ResponseEntity<JsonNode> removed = adjust(token, member, -1, "nothing there", UUID.randomUUID());
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(removed.getBody().get("code").asString()).isEqualTo("CREDIT_ADJUSTMENT_BELOW_ZERO");

        assertThat(adjust(token, member, 40, "first credit", UUID.randomUUID()).getBody().get("balance").asLong())
                .isEqualTo(40);
        assertThat(balance(member)).isEqualTo(40);
    }

    @Test
    void aRemovalRacingAReservationLeavesOnlyOneOfThem() throws Exception {
        UserView admin = newUser("reserve-race");
        UserView member = memberOf(admin, "reserve-race-member", 100);
        String token = loginAs(admin);
        String proof = proof(token);

        List<Boolean> done = together(
                () -> {
                    try {
                        reservations.reserve(member.id(), "teammate_turn", UUID.randomUUID(), null, 70);
                        return true;
                    } catch (InsufficientCreditsException refused) {
                        return false;
                    }
                },
                () -> post(path(member) + "/adjustments", token, body(-70, "race", UUID.randomUUID(), proof),
                        JsonNode.class).getStatusCode() == HttpStatus.OK);

        assertThat(done).containsExactlyInAnyOrder(true, false);
        assertThat(balance(member)).isEqualTo(30);
    }

    @Test
    void aBelowZeroRefusalSpendsTheProof() {
        UserView admin = newUser("spent-proof");
        UserView member = memberOf(admin, "spent-proof-member", 10);
        String token = loginAs(admin);
        String proof = proof(token);

        ResponseEntity<JsonNode> refused = post(path(member) + "/adjustments", token,
                body(-11, "too much", UUID.randomUUID(), proof), JsonNode.class);
        ResponseEntity<JsonNode> reused = post(path(member) + "/adjustments", token,
                body(-1, "again", UUID.randomUUID(), proof), JsonNode.class);

        assertThat(refused.getBody().get("code").asString()).isEqualTo("CREDIT_ADJUSTMENT_BELOW_ZERO");
        assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(reused.getBody().get("code").asString()).isEqualTo("STEP_UP_REQUIRED");
        assertThat(balance(member)).isEqualTo(10);
    }

    @Test
    void anUnconfirmedAccountIsNotAdjusted() {
        UserView admin = newUser("unconfirmed");
        UserView member = memberOf(admin, "unconfirmed-member", 100);
        jdbc.update("UPDATE app_user SET email_confirmed_at = NULL WHERE id = ?", member.id());

        ResponseEntity<JsonNode> refused = adjust(loginAs(admin), member, 10, "too early", UUID.randomUUID());

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(refused.getBody().get("code").asString()).isEqualTo("CREDIT_ADJUSTMENT_UNCONFIRMED");
        assertThat(balance(member)).isEqualTo(100);
        assertThat(adjustmentCount(member)).isZero();
    }

    @Test
    void withoutThePermissionAProofOrTheAccountInScopeNothingMoves() {
        UserView admin = newUser("refusals");
        UserView member = memberOf(admin, "refusals-member", 100);
        UserView manager = userService.createUser(admin.id(), uniqueEmail("manager"), PASSWORD, "manager",
                "OPERATION_MANAGER");
        String managerToken = loginAs(manager);

        assertThat(get(path(member), managerToken, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(adjust(managerToken, member, 10, "no key", UUID.randomUUID()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        String memberToken = loginAs(member);
        assertThat(get(path(member), memberToken, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(path(member) + "/ledger", memberToken, JsonNode.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(adjust(memberToken, member, 10, "self", UUID.randomUUID()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<JsonNode> noProof = post(path(member) + "/adjustments", loginAs(admin),
                body(10, "no proof", UUID.randomUUID(), null), JsonNode.class);
        assertThat(noProof.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(noProof.getBody().get("code").asString()).isEqualTo("STEP_UP_REQUIRED");

        assertThat(adjust(loginAs(newUser("outsider")), member, 10, "other scope", UUID.randomUUID())
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(balance(member)).isEqualTo(100);
        assertThat(adjustmentCount(member)).isZero();
    }

    @Test
    void anAmountOverTheLimitOrAMissingReasonIsRefused() {
        UserView admin = newUser("limits");
        UserView member = memberOf(admin, "limits-member", 1000);
        String token = loginAs(admin);

        assertThat(get(path(member), token, JsonNode.class).getBody().get("adjustmentLimit").asLong()).isEqualTo(500);
        for (long amount : new long[] {0, 501, -501}) {
            ResponseEntity<JsonNode> response = adjust(token, member, amount, "too much", UUID.randomUUID());
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(response.getBody().get("code").asString()).isEqualTo("CREDIT_ADJUSTMENT_AMOUNT");
        }
        ResponseEntity<JsonNode> noReason = adjust(token, member, 5, "  ", UUID.randomUUID());
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(noReason.getBody().get("errors").has("reason")).isTrue();
        assertThat(adjustmentCount(member)).isZero();
    }

    private static String path(UserView member) {
        return "/api/v1/admin/users/" + member.id() + "/credits";
    }

    private static Map<String, Object> body(long amount, String reason, UUID key, String proof) {
        Map<String, Object> body = new HashMap<>();
        body.put("amount", amount);
        body.put("reason", reason);
        body.put("idempotencyKey", key);
        body.put("stepUpProof", proof);
        return body;
    }

    private String proof(String token) {
        return post("/api/v1/me/step-up", token, Map.of("password", PASSWORD, "purpose", "CREDIT_ADJUSTMENT"),
                JsonNode.class).getBody().get("stepUpProof").asString();
    }

    private ResponseEntity<JsonNode> adjust(String token, UserView member, long amount, String reason, UUID key) {
        return post(path(member) + "/adjustments", token, body(amount, reason, key, proof(token)), JsonNode.class);
    }

    private JsonNode items(String path, String token) {
        return get(path, token, JsonNode.class).getBody().get("items");
    }

    private static List<Long> amounts(JsonNode items) {
        List<Long> amounts = new ArrayList<>();
        items.forEach(item -> amounts.add(item.get("amount").asLong()));
        return amounts;
    }

    private static List<String> texts(JsonNode items, String field) {
        List<String> texts = new ArrayList<>();
        items.forEach(item -> texts.add(item.get(field).asString()));
        return texts;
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

    private UserView memberWithBalance(String prefix, long balance) {
        return withBalance(newUser(prefix), balance);
    }

    private UserView memberOf(UserView admin, String prefix, long balance) {
        return withBalance(userService.createUser(admin.id(), uniqueEmail(prefix), PASSWORD, prefix, "MEMBER"),
                balance);
    }

    /** The signup grant creates the wallet after the account commits, on another thread. */
    private UserView withBalance(UserView user, long balance) {
        Instant deadline = Instant.now().plusSeconds(10);
        while (jdbc.queryForObject("SELECT count(*) FROM credit_wallet WHERE user_id = ?", Long.class,
                user.id()) == 0) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("No wallet for user " + user.id() + " within 10 s");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for the wallet", e);
            }
        }
        jdbc.update("UPDATE credit_wallet SET balance = ? WHERE user_id = ?", balance, user.id());
        return user;
    }

    private void clearLedger(UserView user) {
        jdbc.update("DELETE FROM credit_ledger WHERE user_id = ?", user.id());
    }

    private void row(UserView user, String kind, long amount, UUID runId, UUID stepId, Instant at) {
        jdbc.update("INSERT INTO credit_ledger (id, user_id, run_id, run_step_id, kind, amount, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), user.id(), runId, stepId, kind, amount,
                Timestamp.from(at));
    }

    private long balance(UserView user) {
        return jdbc.queryForObject("SELECT balance FROM credit_wallet WHERE user_id = ?", Long.class, user.id());
    }

    private long adjustmentCount(UserView user) {
        return jdbc.queryForObject("SELECT count(*) FROM credit_adjustment WHERE user_id = ?", Long.class, user.id());
    }
}
