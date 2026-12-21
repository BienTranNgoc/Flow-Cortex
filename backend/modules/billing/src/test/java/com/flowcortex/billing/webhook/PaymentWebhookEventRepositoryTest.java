package com.flowcortex.billing.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.billing.payment.PaymentProviderEvent;
import com.flowcortex.billing.payment.PaymentProviderEvent.Kind;
import com.flowcortex.billing.payment.PaymentProviderEvent.Reference;
import com.flowcortex.billing.webhook.PaymentWebhookEventRepository.InsertResult;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import tools.jackson.databind.json.JsonMapper;

class PaymentWebhookEventRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final UUID ID = UUID.randomUUID();
    private static final PaymentProviderEvent EVENT = new PaymentProviderEvent("1", "momo",
            Kind.INBOUND_PAYMENT_CALLBACK,
            new Reference("fc_0123456789abcdef0123456789abcdef", UUID.randomUUID().toString(), "4088878653"),
            "0", "OK", 50_000L, NOW, "qr", NOW);

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final PaymentWebhookEventRepository repo = new PaymentWebhookEventRepository(jdbc);

    @SuppressWarnings("unchecked")
    @Test
    void insertAcceptedRejectedAndReadsWork() throws Exception {
        byte[] raw = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        when(jdbc.update(anyString(), any(SqlParameterSource.class))).thenReturn(1, 0, 1);

        assertThat(repo.insertAccepted("momo", "req-1", EVENT, raw, "127.0.0.1", NOW))
                .isEqualTo(InsertResult.ACCEPTED);
        assertThat(repo.insertAccepted("momo", "req-1", EVENT, raw, "127.0.0.1", NOW))
                .isEqualTo(InsertResult.DUPLICATE);

        UUID rejectedId = repo.insertRejected("momo", "req-2", "bad_sig", raw, "127.0.0.1", NOW);
        assertThat(rejectedId).isNotNull();

        String json = JsonMapper.builder().build().writeValueAsString(EVENT);
        ResultSet eventRs = mock(ResultSet.class);
        when(eventRs.getString(1)).thenReturn(json, "{invalid");
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(eventRs, 0)));

        Optional<PaymentProviderEvent> found = repo.findAcceptedEvent("momo", "req-1");
        assertThat(found).contains(EVENT);
        assertThatThrownBy(() -> repo.findAcceptedEvent("momo", "req-1"))
                .isInstanceOf(IllegalStateException.class);

        ResultSet rawRs = mock(ResultSet.class);
        when(rawRs.getBytes(1)).thenReturn(raw);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(2)).mapRow(rawRs, 0)));
        assertThat(repo.findRawPayload(ID)).contains(raw);
    }
}
