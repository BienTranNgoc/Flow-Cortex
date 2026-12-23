package com.flowcortex.app.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.AbstractPostgresBootTest;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class TopupDatabaseRulesIT extends AbstractPostgresBootTest {

    private final UUID member = UUID.randomUUID();

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM payment_transaction WHERE user_id = ?", member);
        jdbc.update("DELETE FROM credit_ledger WHERE user_id = ?", member);
    }

    private static String code() {
        return "FC" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    private void payment(String provider, String status, Long credits, String transferCode, boolean expiry) {
        jdbc.update("INSERT INTO payment_transaction (id, user_id, kind, item_ref, description, amount_vnd, "
                + "provider, merchant_code, order_ref, request_ref, status, created_at, updated_at, credits, "
                + "transfer_code, expires_at) VALUES (?, ?, 'topup', 'topup:p', 'Top-up', 60000, ?, 'SIMULATED', ?, "
                + "?, ?, now(), now(), ?, ?, CASE WHEN ? THEN now() END)",
                UUID.randomUUID(), member, provider,
                "fc_" + UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID(), status, credits,
                transferCode, expiry);
    }

    private void ledgerTopUp(UUID paymentId) {
        jdbc.update("INSERT INTO credit_ledger (id, user_id, kind, amount, created_at, source_kind, source_id) "
                + "VALUES (?, ?, 'topup', 10000, now(), 'payment', ?)", UUID.randomUUID(), member, paymentId);
    }

    @Test
    void aMemberHoldsAtMostOnePendingVietqrPayment() {
        payment("vietqr", "pending", 10_000L, code(), true);

        assertThatThrownBy(() -> payment("vietqr", "pending", 10_000L, code(), true))
                .isInstanceOf(DuplicateKeyException.class);

        payment("vietqr", "expired", 10_000L, code(), true);
        payment("momo", "pending", null, null, false);
    }

    @Test
    void aTransferCodeIsUsedOnce() {
        String code = code();
        payment("vietqr", "expired", 10_000L, code, true);

        assertThatThrownBy(() -> payment("vietqr", "expired", 10_000L, code, true))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void aVietqrPaymentNeedsItsThreeTerms() {
        assertCheckViolation(() -> payment("vietqr", "pending", null, code(), true));
        assertCheckViolation(() -> payment("vietqr", "pending", 10_000L, null, true));
        assertCheckViolation(() -> payment("vietqr", "pending", 10_000L, code(), false));
        assertCheckViolation(() -> payment("vietqr", "pending", 0L, code(), true));
        assertCheckViolation(() -> payment("vietqr", "pending", 10_000L, "fc-lower", true));
    }

    @Test
    void aPaymentOfAnotherProviderNeedsNoTerms() {
        payment("momo", "pending", null, null, false);
        payment("momo", "pending", null, null, false);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_transaction WHERE user_id = ?", Long.class,
                member)).isEqualTo(2);
    }

    @Test
    void aPaymentIsCreditedOnce() {
        UUID paymentId = UUID.randomUUID();
        ledgerTopUp(paymentId);

        assertThatThrownBy(() -> ledgerTopUp(paymentId)).isInstanceOf(DuplicateKeyException.class);
    }

    private static void assertCheckViolation(ThrowingCallable write) {
        assertThatThrownBy(write)
                .isInstanceOf(DataIntegrityViolationException.class)
                .isNotInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("check constraint");
    }
}
