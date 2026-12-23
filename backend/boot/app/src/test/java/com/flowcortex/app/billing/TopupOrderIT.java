package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

class TopupOrderIT extends AbstractTopupIT {

    @Autowired
    private PaymentLedger ledger;

    @Test
    void anOrderTakesPriceCreditsCodeAndExpiryFromTheServer() {
        Member member = member();

        JsonNode order = json(openRaw(member, Map.of("packageId", MEDIUM, "amount", 1, "priceVnd", 1, "credits", 9)));

        assertThat(order.get("status").asString()).isEqualTo("pending");
        assertThat(order.get("packageId").asString()).isEqualTo(MEDIUM);
        assertThat(order.get("kind").asString()).isEqualTo("topup");
        assertThat(order.get("plan").isNull()).isTrue();
        assertThat(order.get("description").asString()).isEqualTo("Nạp 50.000 credit");
        assertThat(order.get("amount").asLong()).isEqualTo(300_000);
        assertThat(order.get("credits").asLong()).isEqualTo(50_000);
        assertThat(order.get("transferCode").asString()).matches("FC[2-9A-HJ-NP-Z]{10}");
        assertThat(order.get("accountNumber").asString()).isEqualTo("0000000000");
        assertThat(order.get("accountName").asString()).isNotBlank();
        assertThat(order.get("bankName").asString()).contains("999999");
        assertThat(order.get("qrDataUrl").asString()).startsWith("data:image/svg+xml;base64,");
        assertThat(order.get("late").asBoolean()).isFalse();
        assertThat(order.get("hasNotice").asBoolean()).isFalse();
        assertThat(order.get("mismatch").isNull()).isTrue();
        assertThat(order.get("paidAt").isNull()).isTrue();
        assertThat(Duration.between(Instant.parse(order.get("serverTime").asString()),
                Instant.parse(order.get("expiresAt").asString())))
                .isBetween(Duration.ofMinutes(14), Duration.ofMinutes(15));

        Map<String, Object> row = row(order.get("id").asString());
        assertThat(row).containsEntry("provider", "vietqr").containsEntry("kind", "topup")
                .containsEntry("merchant_code", "SIMULATED").containsEntry("item_ref", "topup:" + MEDIUM)
                .containsEntry("amount_vnd", 300_000L).containsEntry("credits", 50_000L);
        assertThat((String) row.get("order_ref")).doesNotContainIgnoringCase(order.get("transferCode").asString());
        assertThat(read(member, order.get("id").asString()).get("transferCode"))
                .isEqualTo(order.get("transferCode"));
    }

    @Test
    void theLedgerStoresTheTermsAnOpeningStates() {
        Member member = member();
        Instant expiry = Instant.parse("2030-01-02T03:04:05Z");

        UUID id = ledger.open(new OpenPayment(member.id(), "topup", "topup:" + SMALL, "Top-up", 60_000L, "vietqr",
                "SIMULATED", Optional.empty(),
                Optional.of(new OpenPayment.OrderTerms(10_000L, "FCTERMSTEST234", expiry)))).transactionId();

        assertThat(row(id.toString())).containsEntry("credits", 10_000L)
                .containsEntry("transfer_code", "FCTERMSTEST234")
                .containsEntry("expires_at", Timestamp.from(expiry));
    }

    @Test
    void twoOrdersHaveDifferentTransferCodes() {
        assertThat(open(member(), SMALL).get("transferCode"))
                .isNotEqualTo(open(member(), SMALL).get("transferCode"));
    }

    @Test
    void aPackageThatDoesNotExistOrIsNotSoldOpensNothing() {
        Member member = member();

        for (String packageId : List.of(UUID.randomUUID().toString(), "a1000000-0000-4000-8000-000000000001",
                "not-an-id")) {
            ResponseEntity<String> response = openRaw(member, Map.of("packageId", packageId));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
        assertThat(openRaw(member, Map.of()).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(orders(member)).isZero();
    }

    @Test
    void anOpenOrderKeepsItsTermsWhenTheCatalogueChanges() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        UUID small = UUID.fromString(SMALL);
        try {
            jdbc.update("UPDATE topup_package SET price_vnd = 99000, credits = 1 WHERE id = ?", small);

            JsonNode order = read(member, id);

            assertThat(order.get("amount").asLong()).isEqualTo(60_000);
            assertThat(order.get("credits").asLong()).isEqualTo(10_000);
        } finally {
            jdbc.update("UPDATE topup_package SET price_vnd = 60000, credits = 10000 WHERE id = ?", small);
        }
    }

    @Test
    void concurrentRequestsForOnePackageShareOneOrder() {
        Member member = member();

        List<ResponseEntity<String>> responses = atOnce(8, () -> openRaw(member, Map.of("packageId", SMALL)));

        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK));
        assertThat(responses).extracting(r -> json(r).get("id").asString()).containsOnly(
                json(responses.getFirst()).get("id").asString());
        assertThat(orders(member)).isEqualTo(1);
    }

    @Test
    void anotherPackageIsRefusedWithTheOpenOrderAndChangesNothing() {
        Member member = member();
        JsonNode first = open(member, SMALL);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "vi");

        ResponseEntity<String> response = restTemplate.exchange(TOPUPS, HttpMethod.POST,
                new HttpEntity<>(Map.of("packageId", MEDIUM), headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode problem = json(response);
        assertThat(problem.get("code").asString()).isEqualTo("open_order_exists");
        assertThat(problem.get("orderId")).isEqualTo(first.get("id"));
        assertThat(problem.get("description").asString()).isEqualTo("Nạp 10.000 credit");
        assertThat(problem.get("amount").asLong()).isEqualTo(60_000);
        assertThat(Instant.parse(problem.get("expiresAt").asString()))
                .isEqualTo(Instant.parse(first.get("expiresAt").asString()));
        assertThat(problem.get("detail").asString()).contains("đơn");
        assertThat(orders(member)).isEqualTo(1);
        assertThat(row(first.get("id").asString())).containsEntry("status", "pending");
    }

    @Test
    void replacingExpiresTheOldOrderAtOnceAndARepeatReturnsTheSameNewOne() {
        Member member = member();
        String old = open(member, SMALL).get("id").asString();
        Map<String, Object> replace = Map.of("packageId", MEDIUM, "replaceOrderId", old);

        JsonNode replacement = json(openRaw(member, replace));
        JsonNode repeated = json(openRaw(member, replace));

        assertThat(replacement.get("amount").asLong()).isEqualTo(300_000);
        assertThat(repeated.get("id")).isEqualTo(replacement.get("id"));
        assertThat(orders(member)).isEqualTo(2);
        assertThat(row(old)).containsEntry("status", "expired");
        assertThat(((Timestamp) row(old).get("expires_at")).toInstant()).isBeforeOrEqualTo(Instant.now());
        assertThat(row(replacement.get("id").asString())).containsEntry("status", "pending");
    }

    @Test
    void concurrentReplacementsLeaveOneNewOrder() {
        Member member = member();
        String old = open(member, SMALL).get("id").asString();
        Map<String, Object> replace = Map.of("packageId", MEDIUM, "replaceOrderId", old);

        List<ResponseEntity<String>> responses = atOnce(6, () -> openRaw(member, replace));

        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK));
        assertThat(responses).extracting(r -> json(r).get("id").asString()).containsOnly(
                json(responses.getFirst()).get("id").asString());
        assertThat(orders(member)).isEqualTo(2);
    }

    @Test
    void anOrderPastItsExpiryMakesWayWithoutAQuestionAndIsRecordedExpired() {
        Member member = member();
        String old = open(member, SMALL).get("id").asString();
        runOut(old);

        assertThat(read(member, old).get("status").asString()).isEqualTo("expired");
        assertThat(row(old)).containsEntry("status", "pending");
        JsonNode next = open(member, MEDIUM);

        assertThat(next.get("status").asString()).isEqualTo("pending");
        assertThat(row(old)).containsEntry("status", "expired").containsEntry("provider_status_at", null);
        assertThat(jdbc.queryForList("SELECT reason FROM payment_transaction_event WHERE transaction_id = ? "
                + "ORDER BY occurred_at", String.class, UUID.fromString(old)))
                .containsExactly("opened", "provider_code:expired");
    }

    @Test
    void anotherMembersOrderIsNotFoundAndCannotBeReplaced() {
        Member owner = member();
        Member other = member();
        JsonNode order = open(owner, SMALL);
        String id = order.get("id").asString();

        for (String path : List.of(id, UUID.randomUUID().toString(), "not-an-id")) {
            ResponseEntity<String> response = get(TOPUPS + "/" + path, other.token(), String.class);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(response.getBody()).doesNotContain(order.get("transferCode").asString(), "60000");
        }
        JsonNode own = json(openRaw(other, Map.of("packageId", MEDIUM, "replaceOrderId", id)));

        assertThat(own.get("id").asString()).isNotEqualTo(id);
        assertThat(row(id)).containsEntry("status", "pending");
        assertThat(get(TOPUPS + "/" + id, null, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aPaidOrderReadsAsPaidAndAsLateOnlyAfterItsExpiry() {
        Member onTime = member();
        String paid = open(onTime, SMALL).get("id").asString();
        Member slow = member();
        String late = open(slow, SMALL).get("id").asString();
        runOut(late);

        pay(paid);
        pay(late);

        JsonNode paidView = read(onTime, paid);
        assertThat(paidView.get("status").asString()).isEqualTo("succeeded");
        assertThat(paidView.get("late").asBoolean()).isFalse();
        assertThat(paidView.get("paidAt").isNull()).isFalse();
        JsonNode lateView = read(slow, late);
        assertThat(lateView.get("status").asString()).isEqualTo("succeeded");
        assertThat(lateView.get("late").asBoolean()).isTrue();
        assertThat(lateView.get("hasNotice").asBoolean()).isTrue();
    }

    @Test
    void theNewestRefusedAmountIsShownWhileTheOrderIsUnpaid() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        jdbc.update("INSERT INTO payment_webhook_event (id, provider, provider_request_id, disposition, event, "
                        + "raw_payload, source_address, received_at, applied_at, application_outcome, "
                        + "application_reason, transaction_id) VALUES (?, 'vietqr', ?, 'accepted', "
                        + "'{\"amount\": 55000}'::jsonb, ''::bytea, '127.0.0.1', now(), now(), 'refused', "
                        + "'amount_mismatch', ?)",
                UUID.randomUUID(), UUID.randomUUID().toString(), UUID.fromString(id));

        JsonNode order = read(member, id);

        assertThat(order.get("mismatch").get("receivedVnd").asLong()).isEqualTo(55_000);
        assertThat(order.get("mismatch").get("expectedVnd").asLong()).isEqualTo(60_000);
        pay(id);
        assertThat(read(member, id).get("mismatch").isNull()).isTrue();
    }

    private static List<ResponseEntity<String>> atOnce(int callers, Supplier<ResponseEntity<String>> call) {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(callers)) {
            List<CompletableFuture<ResponseEntity<String>>> running = IntStream.range(0, callers)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                        return call.get();
                    }, pool))
                    .toList();
            start.countDown();
            return running.stream().map(CompletableFuture::join).toList();
        }
    }
}
