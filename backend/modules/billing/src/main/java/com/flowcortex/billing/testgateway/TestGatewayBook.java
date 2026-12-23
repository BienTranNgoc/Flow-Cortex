package com.flowcortex.billing.testgateway;

import com.flowcortex.billing.payment.PaymentProviderEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** What the test gateway knows of an order: it keeps no books of its own, so it reads the answers it sent. */
class TestGatewayBook {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final NamedParameterJdbcTemplate jdbc;

    TestGatewayBook(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code answer} is null until the payer answered; {@code expiresAt} is null outside checkout. */
    record Entry(long amountVnd, Instant expiresAt, PaymentProviderEvent answer) {
    }

    Optional<Entry> find(String orderRef) {
        return jdbc.query("""
                SELECT t.amount_vnd, o.expires_at, (
                    SELECT w.event::text FROM payment_webhook_event w
                    WHERE w.provider = t.provider AND w.disposition = 'accepted'
                        AND w.event -> 'reference' ->> 'operationRef' = t.order_ref
                    ORDER BY w.received_at DESC, w.id DESC LIMIT 1) AS answer
                FROM payment_transaction t LEFT JOIN payment_checkout_order o ON o.transaction_id = t.id
                WHERE t.provider = :provider AND t.order_ref = :orderRef
                """,
                new MapSqlParameterSource("provider", TestGateway.KEY).addValue("orderRef", orderRef),
                (rs, row) -> {
                    Timestamp expiresAt = rs.getTimestamp("expires_at");
                    String answer = rs.getString("answer");
                    return new Entry(rs.getLong("amount_vnd"), expiresAt == null ? null : expiresAt.toInstant(),
                            answer == null ? null : MAPPER.readValue(answer, PaymentProviderEvent.class));
                }).stream().findFirst();
    }
}
