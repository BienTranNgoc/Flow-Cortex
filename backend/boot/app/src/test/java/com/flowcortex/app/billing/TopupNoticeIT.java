package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.vietqr.NoticeIntake;
import com.flowcortex.billing.vietqr.NoticeOutcome;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

/** A simulated bank notice from the request to the payment it moves, or leaves alone. */
class TopupNoticeIT extends AbstractTopupIT {

    @Autowired
    private NoticeIntake intake;

    @Autowired
    private LedgerApplier applier;

    @Autowired
    private PaymentWebhookEventRepository inbox;

    @Test
    void anExactNoticePaysTheOrderAtOnceThroughTheInbox() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();

        JsonNode paid = simulate(member, id, "exact");

        assertThat(paid.get("outcome").asString()).isEqualTo("paid");
        assertThat(paid.get("status").asString()).isEqualTo("succeeded");
        assertThat(paid.get("id").asString()).isEqualTo(id);
        assertThat(paid.get("late").asBoolean()).isFalse();
        assertThat(paid.get("hasNotice").asBoolean()).isTrue();
        assertThat(notices(id)).containsExactly("applied");
        assertThat(jdbc.queryForList("SELECT reason FROM payment_transaction_event WHERE transaction_id = ? "
                + "ORDER BY occurred_at", String.class, UUID.fromString(id)))
                .containsExactly("opened", "provider_code:paid");
    }

    @Test
    void aWrongAmountPaysNothingAndIsShownUntilAnExactNoticeFollows() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();

        assertThat(simulate(member, id, "short").get("outcome").asString()).isEqualTo("amount_mismatch");
        JsonNode reloaded = read(member, id);
        assertThat(reloaded.get("status").asString()).isEqualTo("pending");
        assertThat(reloaded.get("mismatch").get("receivedVnd").asLong()).isEqualTo(55_000);
        assertThat(reloaded.get("mismatch").get("expectedVnd").asLong()).isEqualTo(60_000);

        JsonNode over = simulate(member, id, "over");
        assertThat(over.get("outcome").asString()).isEqualTo("amount_mismatch");
        assertThat(over.get("mismatch").get("receivedVnd").asLong()).isEqualTo(70_000);
        assertThat(row(id)).containsEntry("status", "pending");

        JsonNode paid = simulate(member, id, "exact");
        assertThat(paid.get("outcome").asString()).isEqualTo("paid");
        assertThat(paid.get("mismatch").isNull()).isTrue();
    }

    @Test
    void theRightAmountWithContentNamingNoOrderChangesNothing() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();

        JsonNode answer = simulate(member, id, "wrong_content");

        assertThat(answer.get("outcome").asString()).isEqualTo("not_matched");
        assertThat(answer.get("status").asString()).isEqualTo("pending");
        assertThat(answer.get("mismatch").isNull()).isTrue();
        assertThat(answer.get("hasNotice").asBoolean()).isFalse();
        assertThat(jdbc.queryForList("SELECT reason FROM payment_webhook_event WHERE provider = 'vietqr' "
                + "AND disposition = 'rejected'", String.class)).containsExactly("no_matching_order");
        assertThat(simulateRaw(member, id, "resend_last").getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void theCodeIsFoundInsideBankTextAndAnUnreadableNoticeChangesNothing() {
        Member member = member();
        JsonNode order = open(member, SMALL);
        String id = order.get("id").asString();

        assertThat(intake.receive("{".getBytes(StandardCharsets.UTF_8), "127.0.0.1"))
                .isEqualTo(NoticeOutcome.NOT_MATCHED);
        assertThat(row(id)).containsEntry("status", "pending");

        String content = "mbvcb.123." + order.get("transferCode").asString().toLowerCase() + ".CT tu 0123";
        String raw = """
                {"id": %d, "transactionDate": "2030-01-01 10:00:00", "content": "%s", "transferType": "in",
                 "transferAmount": 60000}""".formatted(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                content);

        assertThat(intake.receive(raw.getBytes(StandardCharsets.UTF_8), "127.0.0.1")).isEqualTo(NoticeOutcome.PAID);
        assertThat(row(id)).containsEntry("status", "succeeded");
    }

    @Test
    void nothingToSendAgainIsRefusedAndChangesNothing() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();

        ResponseEntity<String> response = simulateRaw(member, id, "resend_last");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(response).get("code").asString()).isEqualTo("no_notice_to_resend");
        assertThat(json(response).get("detail").asString()).isNotBlank();
        assertThat(row(id)).containsEntry("status", "pending");
        assertThat(notices(id)).isEmpty();
    }

    @Test
    void theSameNoticeAgainAndASecondPaymentChangeNothing() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        simulate(member, id, "exact");

        JsonNode again = simulate(member, id, "resend_last");
        assertThat(again.get("outcome").asString()).isEqualTo("already_processed");
        assertThat(notices(id)).containsExactly("applied");

        JsonNode second = simulate(member, id, "exact");
        assertThat(second.get("outcome").asString()).isEqualTo("already_paid");
        assertThat(second.get("status").asString()).isEqualTo("succeeded");
        assertThat(notices(id)).containsExactly("applied", "skipped");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_transaction_event WHERE transaction_id = ?",
                Long.class, UUID.fromString(id))).isEqualTo(2);
    }

    @Test
    void anExactNoticeStillPaysAnOrderThatRanOutAndMarksItLate() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        runOut(id);

        JsonNode paid = simulate(member, id, "exact");

        assertThat(paid.get("outcome").asString()).isEqualTo("paid");
        assertThat(paid.get("status").asString()).isEqualTo("succeeded");
        assertThat(paid.get("late").asBoolean()).isTrue();
    }

    @Test
    void aReplacedOrderCanStillBePaidAndTheNewerOneStaysOpen() throws InterruptedException {
        Member member = member();
        String old = open(member, SMALL).get("id").asString();
        String newer = json(openRaw(member, Map.of("packageId", MEDIUM, "replaceOrderId", old))).get("id").asString();
        // The bank states whole seconds: a payment in the second of the replacement is not after it.
        Thread.sleep(1100);

        JsonNode paid = simulate(member, old, "exact");

        assertThat(paid.get("status").asString()).isEqualTo("succeeded");
        assertThat(paid.get("late").asBoolean()).isTrue();
        assertThat(row(newer)).containsEntry("status", "pending");
    }

    @Test
    void aNoticeStoredBeforeTheExpiryStillPaysAfterTheExpiryWasRecorded() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        storeExactNotice(inbox, row(id));
        runOut(id);
        open(member, MEDIUM);
        assertThat(row(id)).containsEntry("status", "expired");

        applier.applyPending();

        assertThat(row(id)).containsEntry("status", "succeeded");
    }

    @Test
    void anotherMembersOrderCannotBeSimulatedAndAnUnknownKindIsRefused() {
        Member owner = member();
        String id = open(owner, SMALL).get("id").asString();

        assertThat(simulateRaw(member(), id, "exact").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(simulateRaw(owner, id, "free").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post(TOPUPS + "/" + id + "/simulated-notices", owner.token(), Map.of(), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(row(id)).containsEntry("status", "pending");
        assertThat(notices(id)).isEmpty();
    }

    @Test
    void aPaidTestPaymentCannotBeRefundedThroughTheApiAndUsesNoTurn() {
        Member member = member();
        String id = open(member, SMALL).get("id").asString();
        simulate(member, id, "exact");
        String payment = "/api/v1/billing/transactions/" + id;

        JsonNode before = json(get(payment + "/refund-eligibility", member.token(), String.class));
        ResponseEntity<String> asked = post(payment + "/refund-request", member.token(), Map.of(), String.class);
        JsonNode after = json(get(payment + "/refund-eligibility", member.token(), String.class));

        assertThat(before.get("right").get("verdict").asString()).isEqualTo("refused");
        assertThat(before.get("right").get("refusal").asString()).isEqualTo("simulated_payment");
        assertThat(asked.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(json(asked).get("refusal").asString()).isEqualTo("simulated_payment");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refund_request WHERE user_id = ?", Long.class,
                member.id())).isZero();
        assertThat(after.get("turns").get("used").asInt()).isZero();
        assertThat(after.get("request").isNull()).isTrue();
    }

    /** What the applier decided for each notice linked to the order, oldest first. */
    private List<String> notices(String orderId) {
        return jdbc.queryForList("SELECT application_outcome FROM payment_webhook_event WHERE transaction_id = ? "
                + "ORDER BY received_at", String.class, UUID.fromString(orderId));
    }
}
