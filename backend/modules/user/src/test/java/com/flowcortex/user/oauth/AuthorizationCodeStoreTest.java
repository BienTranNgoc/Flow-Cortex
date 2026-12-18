package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class AuthorizationCodeStoreTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuthorizationCodeStore store = new AuthorizationCodeStore(jdbc);

    @Test
    void insertAndMarkIssuedDelegateToJdbc() {
        Instant created = Instant.parse("2026-03-01T10:00:00Z");
        Instant expires = created.plusSeconds(300);
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        AuthorizationCode code = new AuthorizationCode("hash", "mcp_1", userId, "http://127.0.0.1/cb",
                "challenge", "mcp", created, expires, null, null);

        store.insert(code);
        verify(jdbc).update(anyString(), eq("hash"), eq("mcp_1"), eq(userId), eq("http://127.0.0.1/cb"),
                eq("challenge"), eq("mcp"), eq(Timestamp.from(created)), eq(Timestamp.from(expires)));

        store.markIssued("hash", tokenId);
        verify(jdbc).update(anyString(), eq(tokenId), eq("hash"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void redeemAndFindMapNullableRedeemedAt() {
        Instant created = Instant.parse("2026-03-01T10:00:00Z");
        Instant expires = created.plusSeconds(300);
        Instant redeemed = created.plusSeconds(10);
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();

        when(jdbc.query(anyString(), any(RowMapper.class), eq(Timestamp.from(redeemed)), eq("hash"),
                eq(Timestamp.from(redeemed)))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("code_hash")).thenReturn("hash");
            when(rs.getString("client_id")).thenReturn("mcp_1");
            when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
            when(rs.getString("redirect_uri")).thenReturn("http://127.0.0.1/cb");
            when(rs.getString("code_challenge")).thenReturn("challenge");
            when(rs.getString("scope")).thenReturn("mcp");
            when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(created));
            when(rs.getTimestamp("expires_at")).thenReturn(Timestamp.from(expires));
            when(rs.getTimestamp("redeemed_at")).thenReturn(Timestamp.from(redeemed));
            when(rs.getObject("issued_token_id", UUID.class)).thenReturn(tokenId);
            return List.of(mapper.mapRow(rs, 0));
        });

        AuthorizationCode found = store.redeem("hash", redeemed).orElseThrow();
        assertThat(found.redeemed()).isTrue();
        assertThat(found.issuedTokenId()).isEqualTo(tokenId);

        when(jdbc.query(anyString(), any(RowMapper.class), eq("hash2"))).thenAnswer(inv -> {
            RowMapper<?> mapper = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("code_hash")).thenReturn("hash2");
            when(rs.getString("client_id")).thenReturn("mcp_1");
            when(rs.getObject("user_id", UUID.class)).thenReturn(userId);
            when(rs.getString("redirect_uri")).thenReturn("http://127.0.0.1/cb");
            when(rs.getString("code_challenge")).thenReturn("challenge");
            when(rs.getString("scope")).thenReturn("mcp");
            when(rs.getTimestamp("created_at")).thenReturn(Timestamp.from(created));
            when(rs.getTimestamp("expires_at")).thenReturn(Timestamp.from(expires));
            when(rs.getTimestamp("redeemed_at")).thenReturn(null);
            when(rs.getObject("issued_token_id", UUID.class)).thenReturn(null);
            return List.of(mapper.mapRow(rs, 0));
        });

        AuthorizationCode unredeemed = store.find("hash2").orElseThrow();
        assertThat(unredeemed.redeemed()).isFalse();
    }
}
