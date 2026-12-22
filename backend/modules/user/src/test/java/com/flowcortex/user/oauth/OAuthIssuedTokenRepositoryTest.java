package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class OAuthIssuedTokenRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final OAuthIssuedTokenRepository repo = new OAuthIssuedTokenRepository(jdbc);

    @Test
    void insertAndIssuedToDelegateToJdbc() {
        UUID tokenId = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-01T10:00:00Z");

        repo.insert(tokenId, "mcp_1", now);
        verify(jdbc).update(anyString(), eq(tokenId), eq("mcp_1"), eq(Timestamp.from(now)));

        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(tokenId), eq("mcp_1"))).thenReturn(1);
        assertThat(repo.issuedTo(tokenId, "mcp_1")).isTrue();

        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(tokenId), eq("mcp_2"))).thenReturn(null);
        assertThat(repo.issuedTo(tokenId, "mcp_2")).isFalse();

        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(tokenId), eq("mcp_3"))).thenReturn(0);
        assertThat(repo.issuedTo(tokenId, "mcp_3")).isFalse();
    }
}
