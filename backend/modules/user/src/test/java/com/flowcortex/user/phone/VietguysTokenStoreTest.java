package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.phone.CredentialSealer.CredentialUnreadableException;
import com.flowcortex.user.phone.VietguysHttp.Answer;
import com.flowcortex.user.phone.VietguysHttp.NotSent;
import com.flowcortex.user.phone.VietguysHttp.Unconfirmed;
import com.flowcortex.user.phone.VietguysTokenStore.TokenUnavailableException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;

class VietguysTokenStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-16T08:00:00Z");
    private static final URI TOKEN_URL = URI.create("https://api.vietguys.biz/token");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final VietguysHttp http = mock(VietguysHttp.class);
    private final CredentialSealer sealer = mock(CredentialSealer.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final SmsCarrierTelemetry telemetry = new SmsCarrierTelemetry(meters);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private VietguysTokenStore store() {
        return new VietguysTokenStore(jdbc, txManager, http, sealer, TOKEN_URL, "vg-user", "seed-secret", clock,
                telemetry);
    }

    @Test
    void seedStoresOrKeepsUnchangedAndClearsCache() {
        when(sealer.seal(VietguysTokenStore.ACCOUNT, "seed-secret")).thenReturn("sealed-seed");
        when(jdbc.update(anyString(), eq(VietguysTokenStore.ACCOUNT), eq("sealed-seed"), anyString(),
                eq(Timestamp.from(NOW)))).thenReturn(1).thenReturn(0);

        VietguysTokenStore s = store();
        s.afterSingletonsInstantiated();
        s.seed();

        verify(jdbc, org.mockito.Mockito.times(2)).update(contains("INSERT INTO sms_provider_credential"),
                eq(VietguysTokenStore.ACCOUNT), eq("sealed-seed"), anyString(), eq(Timestamp.from(NOW)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void accessTokenReturnsStoredTokenAndCachesIt() {
        Instant validExpiry = NOW.plusSeconds(14_400);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", "acc-enc",
                        Timestamp.from(validExpiry), VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenReturn("plain-access");

        VietguysTokenStore s = store();
        assertThat(s.accessToken()).isEqualTo("plain-access");
        assertThat(s.accessToken()).isEqualTo("plain-access");

        verify(jdbc, org.mockito.Mockito.times(1)).query(anyString(), any(RowMapper.class),
                eq(VietguysTokenStore.ACCOUNT));
    }

    @Test
    @SuppressWarnings("unchecked")
    void accessTokenThrowsWhenUnseededOrReseedRequiredOrUnreadable() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenReturn(List.of());
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.UNSEEDED);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", "acc-enc",
                        Timestamp.from(NOW.plusSeconds(14_400)), VietguysTokenStore.RESEED_REQUIRED)));
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.RESEED_REQUIRED);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", "acc-enc",
                        Timestamp.from(NOW.plusSeconds(14_400)), VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenThrow(new CredentialUnreadableException());
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.RESEED_REQUIRED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void accessTokenRenewsWithReadableAndFallbackExpiry() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", null, null,
                        VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "ref-enc")).thenReturn("plain-refresh");
        when(sealer.seal(VietguysTokenStore.ACCOUNT, "new-ref")).thenReturn("new-ref-enc");
        when(sealer.seal(VietguysTokenStore.ACCOUNT, "new-acc")).thenReturn("new-acc-enc");

        long futureEpoch = NOW.plusSeconds(18_000).getEpochSecond();
        String okBody = "{\"error\":0,\"data\":{\"access_token\":\"new-acc\",\"refresh_token\":\"new-ref\",\"expired_at\":"
                + futureEpoch + "}}";
        when(http.post(eq(TOKEN_URL), any(), eq("application/json"), any()))
                .thenReturn(new Answer(200, okBody.getBytes(StandardCharsets.UTF_8)));

        assertThat(store().accessToken()).isEqualTo("new-acc");
        assertThat(meters.counter(SmsCarrierTelemetry.RENEWAL, "outcome", "renewed").count()).isEqualTo(1.0);

        String fallbackBody = "{\"error\":0,\"data\":{\"access_token\":\"new-acc\",\"refresh_token\":\"new-ref\"}}";
        when(http.post(eq(TOKEN_URL), any(), eq("application/json"), any()))
                .thenReturn(new Answer(200, fallbackBody.getBytes(StandardCharsets.UTF_8)));

        assertThat(store().accessToken()).isEqualTo("new-acc");
        assertThat(meters.counter(SmsCarrierTelemetry.RENEWAL, "outcome", "renewed_fallback").count()).isEqualTo(1.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void accessTokenRenewalHandlesLockRaceAndAllFailureModes() {
        when(jdbc.query(contains("FOR UPDATE"), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenReturn(List.of());
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    if (sql.contains("FOR UPDATE")) {
                        return List.of();
                    }
                    return List.of(mapRow(inv.getArgument(1), "ref-enc", null, null, VietguysTokenStore.ACTIVE));
                });
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.UNSEEDED);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0);
                    if (sql.contains("FOR UPDATE")) {
                        return List.of(mapRow(inv.getArgument(1), "ref-enc", "fresh-enc",
                                Timestamp.from(NOW.plusSeconds(14_400)), VietguysTokenStore.ACTIVE));
                    }
                    return List.of(mapRow(inv.getArgument(1), "ref-enc", null, null, VietguysTokenStore.ACTIVE));
                });
        when(sealer.open(VietguysTokenStore.ACCOUNT, "fresh-enc")).thenReturn("fresh-token");
        when(sealer.open(VietguysTokenStore.ACCOUNT, "ref-enc")).thenReturn("plain-refresh");
        assertThat(store().accessToken()).isEqualTo("fresh-token");

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", null, null,
                        VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "ref-enc"))
                .thenThrow(new CredentialUnreadableException())
                .thenReturn("plain-refresh");
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.RESEED_REQUIRED);

        when(http.post(eq(TOKEN_URL), any(), eq("application/json"), any()))
                .thenReturn(new NotSent("timeout"))
                .thenReturn(new Unconfirmed("eof"))
                .thenReturn(new Answer(200, "not-json".getBytes(StandardCharsets.UTF_8)))
                .thenReturn(new Answer(200, "{\"error\":-15}".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> store().accessToken()).isInstanceOf(TokenUnavailableException.class);
        assertThatThrownBy(() -> store().accessToken()).isInstanceOf(TokenUnavailableException.class);
        assertThatThrownBy(() -> store().accessToken()).isInstanceOf(TokenUnavailableException.class);
        assertThatThrownBy(() -> store().accessToken())
                .isInstanceOf(TokenUnavailableException.class)
                .hasMessageContaining(VietguysTokenStore.RESEED_REQUIRED);
        assertThat(meters.counter(SmsCarrierTelemetry.RENEWAL, "outcome", "rejected").count()).isEqualTo(1.0);
        assertThat(meters.counter(SmsCarrierTelemetry.RENEWAL, "outcome", "failed").count()).isEqualTo(3.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void discardClearsMatchingStoredTokenOnly() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenReturn(List.of());
        store().discard("tok");
        verify(jdbc, never()).update(contains("UPDATE sms_provider_credential"), any(), any(), any());

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", "acc-enc",
                        Timestamp.from(NOW.plusSeconds(1000)), VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenReturn("other-tok");
        store().discard("tok");
        verify(jdbc, never()).update(contains("UPDATE sms_provider_credential"), any(), any(), any());

        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenReturn("tok");
        store().discard("tok");
        verify(jdbc).update(contains("UPDATE sms_provider_credential"), eq(Timestamp.from(NOW)),
                eq(VietguysTokenStore.ACCOUNT), eq("acc-enc"));

        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenThrow(new CredentialUnreadableException());
        store().discard("tok");
    }

    @Test
    @SuppressWarnings("unchecked")
    void credentialStateCoversAllOutcomes() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenReturn(List.of());
        assertThat(store().credentialState()).isEqualTo(VietguysTokenStore.UNSEEDED);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", null, null,
                        VietguysTokenStore.RESEED_REQUIRED)));
        assertThat(store().credentialState()).isEqualTo(VietguysTokenStore.RESEED_REQUIRED);

        when(jdbc.query(anyString(), any(RowMapper.class), eq(VietguysTokenStore.ACCOUNT)))
                .thenAnswer(inv -> List.of(mapRow(inv.getArgument(1), "ref-enc", "acc-enc",
                        Timestamp.from(NOW.plusSeconds(1000)), VietguysTokenStore.ACTIVE)));
        when(sealer.open(VietguysTokenStore.ACCOUNT, "ref-enc")).thenReturn("ref");
        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenReturn("acc");
        assertThat(store().credentialState()).isEqualTo(VietguysTokenStore.ACTIVE);

        when(sealer.open(VietguysTokenStore.ACCOUNT, "acc-enc")).thenThrow(new CredentialUnreadableException());
        assertThat(store().credentialState()).isEqualTo(VietguysTokenStore.RESEED_REQUIRED);
    }

    private static Object mapRow(RowMapper<?> mapper, String refreshEnc, String accessEnc,
            Timestamp accessExpiresAt, String state) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("refresh_token_enc")).thenReturn(refreshEnc);
        when(rs.getString("access_token_enc")).thenReturn(accessEnc);
        when(rs.getTimestamp("access_expires_at")).thenReturn(accessExpiresAt);
        when(rs.getString("state")).thenReturn(state);
        return mapper.mapRow(rs, 0);
    }
}
