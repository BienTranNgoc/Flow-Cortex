package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.billing.ledger.LedgerApplier;
import com.flowcortex.billing.ledger.OpenPayment;
import com.flowcortex.billing.ledger.PaymentLedger;
import com.flowcortex.billing.provider.PaymentProviders;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository;
import com.flowcortex.user.api.UserView;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Nothing configured: the simulation is off. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class TopupSwitchedOffIT extends AbstractWorkflowHttpIT {

    private static final String NOTICES = "SELECT count(*) FROM payment_webhook_event WHERE provider = 'vietqr'";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentProviders providers;

    @Autowired
    private PaymentLedger ledger;

    @Autowired
    private LedgerApplier applier;

    @Autowired
    private PaymentWebhookEventRepository inbox;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void theOrderRoutesAreRefusedAsSwitchedOffAndNoRowIsWritten() {
        UserView member = newUser("topup-off");
        String token = loginAs(member);
        long noticesBefore = count(NOTICES);

        ResponseEntity<String> opened = post("/api/v1/billing/topups", token,
                Map.of("packageId", "a1000000-0000-4000-8000-000000000009"), String.class);
        ResponseEntity<String> read = get("/api/v1/billing/topups/" + UUID.randomUUID(), token, String.class);

        ResponseEntity<String> simulated = post("/api/v1/billing/topups/" + UUID.randomUUID() + "/simulated-notices",
                token, Map.of("kind", "exact"), String.class);

        assertThat(post("/api/v1/billing/plan-orders", token, Map.of("planId", "basic"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(get("/api/v1/billing/plan", token, String.class).getStatusCode())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(post("/api/v1/billing/plan/simulated-time", token, Map.of("to", "period_end"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(simulated.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(providers.keys()).doesNotContain("vietqr");
        assertThat(count("SELECT count(*) FROM payment_transaction WHERE user_id = ?", member.id())).isZero();
        assertThat(count(NOTICES)).isEqualTo(noticesBefore);
    }

    @Test
    void aNoticeStoredBeforeTheSwitchWentOffIsStillAppliedOnce() throws InterruptedException {
        UUID member = newUser("topup-off").id();
        String code = "FC" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        UUID id = new TransactionTemplate(transactionManager).execute(tx -> ledger.open(new OpenPayment(member,
                "topup", "topup:a1000000-0000-4000-8000-000000000009", "Nạp 10.000 credit", 60_000, "vietqr",
                "FCTEST", Optional.empty(), Optional.of(new OpenPayment.OrderTerms(10_000, code,
                        Instant.now().plus(Duration.ofMinutes(15)))))).transactionId());
        try {
            AbstractTopupIT.storeExactNotice(inbox,
                    jdbc.queryForMap("SELECT * FROM payment_transaction WHERE id = ?", id));

            applier.applyPending();
            applier.applyPending();
            awaitCredit(id);

            assertThat(jdbc.queryForObject("SELECT status FROM payment_transaction WHERE id = ?", String.class, id))
                    .isEqualTo("succeeded");
            assertThat(count("SELECT count(*) FROM payment_transaction_event WHERE transaction_id = ? "
                    + "AND reason = 'provider_code:paid'", id)).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM credit_ledger WHERE source_id = ? AND kind = 'topup'", id))
                    .isEqualTo(1);
        } finally {
            jdbc.update("DELETE FROM credit_ledger WHERE source_id = ? AND kind = 'topup'", id);
            jdbc.update("DELETE FROM payment_reconciliation_schedule WHERE transaction_id = ?", id);
            jdbc.update("DELETE FROM payment_webhook_event WHERE transaction_id = ? OR "
                    + "(provider = 'vietqr' AND transaction_id IS NULL)", id);
            jdbc.update("DELETE FROM payment_transaction_event WHERE transaction_id = ?", id);
            jdbc.update("DELETE FROM payment_transaction WHERE id = ?", id);
        }
    }

    private long count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Long.class, arguments);
    }

    /** The credit is added after the payment commits. */
    private void awaitCredit(UUID payment) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (count("SELECT count(*) FROM credit_ledger WHERE source_id = ?", payment) == 0) {
            assertThat(Instant.now()).as("waiting for the credit").isBefore(deadline);
            Thread.sleep(50);
        }
    }
}
