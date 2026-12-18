package com.flowcortex.user.oauth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.flowcortex.user.application.AuditEventWriter;
import com.flowcortex.user.application.AuthEventType;
import com.flowcortex.user.pat.OAuthTokenIssuer;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReplayRevocationTest {

    private final OAuthTokenIssuer issuer = mock(OAuthTokenIssuer.class);
    private final AuditEventWriter audit = mock(AuditEventWriter.class);
    private final ReplayRevocation revocation = new ReplayRevocation(issuer, audit);

    @Test
    void revokesIssuedTokenAndAuditsWhenTokenIdPresent() {
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-01T10:00:00Z");
        AuthorizationCode code = new AuthorizationCode("h", "mcp_1", userId, "http://127.0.0.1/cb",
                "c", "mcp", now, now.plusSeconds(60), now, tokenId);

        revocation.apply(code, "10.0.0.1");

        verify(issuer).revoke(userId, tokenId, "mcp_1");
        verify(audit).write(eq(AuthEventType.OAUTH_CODE_REPLAYED), eq(userId), eq("10.0.0.1"), eq(null), any());
    }

    @Test
    void skipsRevokeWhenNoTokenWasIssued() {
        UUID userId = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-01T10:00:00Z");
        AuthorizationCode code = new AuthorizationCode("h", "mcp_1", userId, "http://127.0.0.1/cb",
                "c", "mcp", now, now.plusSeconds(60), now, null);

        revocation.apply(code, "10.0.0.1");

        verifyNoInteractions(issuer);
        verify(audit).write(eq(AuthEventType.OAUTH_CODE_REPLAYED), eq(userId), eq("10.0.0.1"), eq(null), any());
    }
}
