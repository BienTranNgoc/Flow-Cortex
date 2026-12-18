package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.user.api.StepUpProofs;
import com.flowcortex.user.api.StepUpPurpose;
import com.flowcortex.user.application.AuditEventWriter;
import com.flowcortex.user.application.AuthEventType;
import com.flowcortex.user.application.OpaqueTokens;
import com.flowcortex.user.oauth.AuthorizationRequestCheck.Params;
import com.flowcortex.user.oauth.McpOAuthService.CheckView;
import com.flowcortex.user.oauth.McpOAuthService.ExchangeRequest;
import com.flowcortex.user.pat.OAuthTokenIssuer;
import com.flowcortex.user.pat.OAuthTokenIssuer.Issued;
import com.flowcortex.user.pat.OAuthTokenIssuer.Live;
import com.flowcortex.user.pat.PatLimitReachedException;
import com.flowcortex.user.pat.PatMfaRequiredException;
import com.flowcortex.user.pat.PatNotEligibleException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class McpOAuthServiceTest {

    private final OAuthClientService clients = mock(OAuthClientService.class);
    private final AuthorizationCodeStore codes = mock(AuthorizationCodeStore.class);
    private final OAuthIssuedTokenRepository issuedTokens = mock(OAuthIssuedTokenRepository.class);
    private final OAuthTokenIssuer issuer = mock(OAuthTokenIssuer.class);
    private final StepUpProofs stepUpProofs = mock(StepUpProofs.class);
    private final AuditEventWriter audit = mock(AuditEventWriter.class);
    private final ReplayRevocation replayRevocation = mock(ReplayRevocation.class);
    private final Instant now = Instant.parse("2026-03-01T10:00:00Z");
    private final McpOAuthService service = new McpOAuthService(
            clients, codes, issuedTokens, issuer, stepUpProofs, audit, replayRevocation,
            Clock.fixed(now, ZoneOffset.UTC));

    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final String CHALLENGE = s256(VERIFIER);
    private static final String REDIRECT = "http://127.0.0.1:8080/cb";
    private final OAuthClient client = new OAuthClient("mcp_1", null, "Claude",
            List.of(REDIRECT), OAuthClient.AUTH_NONE, now);

    private static String s256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private Params validParams(String state, String redirect) {
        return new Params("code", "mcp_1", redirect, CHALLENGE, "S256", "mcp", state, null);
    }

    @Test
    void checkReturnsEligibilityAndRefusesUnknownClientOrRedirect() {
        when(clients.find("mcp_1")).thenReturn(Optional.of(client));
        when(issuer.eligibleToManage(any())).thenReturn(true);
        when(issuer.mfaSatisfied(true)).thenReturn(true);
        when(issuer.mfaSatisfied(false)).thenReturn(false);

        UUID userId = UUID.randomUUID();
        CheckView eligible = service.check(userId, validParams("st", REDIRECT), true);
        assertThat(eligible.eligible()).isTrue();
        assertThat(eligible.error()).isNull();

        CheckView noMfa = service.check(userId, validParams("st", REDIRECT), false);
        assertThat(noMfa.eligible()).isFalse();

        when(clients.find("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.check(userId, new Params("code", "missing", REDIRECT, CHALLENGE, "S256",
                "mcp", null, null), true))
                .isInstanceOf(OAuthRequestRefusedException.class);

        assertThatThrownBy(() -> service.check(userId, validParams(null, "http://127.0.0.1:9999/other"), true))
                .isInstanceOf(OAuthRequestRefusedException.class);
    }

    @Test
    void grantEnforcesPolicyAndStoresHashedCode() {
        UUID userId = UUID.randomUUID();
        when(clients.find("mcp_1")).thenReturn(Optional.of(client));

        Params badParams = new Params("token", "mcp_1", REDIRECT, CHALLENGE, "S256", "mcp", null, null);
        assertThatThrownBy(() -> service.grant(userId, badParams, "p", "1.1.1.1", "ua", true))
                .isInstanceOf(OAuthRequestRefusedException.class);

        when(issuer.eligibleToManage(userId)).thenReturn(false);
        assertThatThrownBy(() -> service.grant(userId, validParams(null, REDIRECT), "p", "1.1.1.1", "ua", true))
                .isInstanceOf(PatNotEligibleException.class);

        when(issuer.eligibleToManage(userId)).thenReturn(true);
        when(issuer.atCap(userId)).thenReturn(true);
        assertThatThrownBy(() -> service.grant(userId, validParams(null, REDIRECT), "p", "1.1.1.1", "ua", true))
                .isInstanceOf(PatLimitReachedException.class);

        when(issuer.atCap(userId)).thenReturn(false);
        when(issuer.mfaSatisfied(false)).thenReturn(false);
        assertThatThrownBy(() -> service.grant(userId, validParams(null, REDIRECT), "p", "1.1.1.1", "ua", false))
                .isInstanceOf(PatMfaRequiredException.class);

        when(issuer.mfaSatisfied(true)).thenReturn(true);
        String redirect = service.grant(userId, validParams("s 1", REDIRECT), "proof", "1.1.1.1", "ua", true);

        verify(stepUpProofs).consume(userId, StepUpPurpose.PAT_CREATE, "proof");
        verify(codes).insert(any(AuthorizationCode.class));
        verify(audit).write(eq(AuthEventType.OAUTH_CONSENT_GRANTED), eq(userId), eq("1.1.1.1"), eq("ua"), any());
        assertThat(redirect).startsWith(REDIRECT + "?code=").contains("&state=s%201");
        assertThat(McpOAuthService.redirectTo(REDIRECT + "?x=1", "c1", "s 1"))
                .isEqualTo(REDIRECT + "?x=1&code=c1&state=s%201");
    }

    @Test
    void exchangeCoversDeniedAndGrantedOutcomes() {
        UUID userId = UUID.randomUUID();
        String rawCode = "raw-code";
        String hash = OpaqueTokens.hash(rawCode);
        AuthorizationCode row = new AuthorizationCode(hash, "mcp_1", userId, REDIRECT, CHALLENGE, "mcp",
                now, now.plusSeconds(300), null, null);

        when(codes.redeem(hash, now)).thenReturn(Optional.empty());
        when(codes.find(hash)).thenReturn(Optional.empty());
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);
        verifyNoInteractions(replayRevocation);

        AuthorizationCode replayedRow = new AuthorizationCode(hash, "mcp_1", userId, REDIRECT, CHALLENGE, "mcp",
                now, now.plusSeconds(300), now.minusSeconds(5), UUID.randomUUID());
        when(codes.find(hash)).thenReturn(Optional.of(replayedRow));
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);
        verify(replayRevocation).apply(replayedRow, "1.1.1.1");

        when(codes.redeem(hash, now)).thenReturn(Optional.of(
                new AuthorizationCode(hash, "other", userId, REDIRECT, CHALLENGE, "mcp", now, now.plusSeconds(60), null, null)));
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);

        when(codes.redeem(hash, now)).thenReturn(Optional.of(row));
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, "http://127.0.0.1/other"), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);
        assertThat(service.exchange(client,
                new ExchangeRequest(rawCode, "wrong-verifier-with-enough-length-01234567890", REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);

        when(issuer.issue(userId, "MCP: Claude", "mcp_1")).thenThrow(new PatNotEligibleException());
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);

        org.mockito.Mockito.doThrow(new PatLimitReachedException()).when(issuer).issue(userId, "MCP: Claude", "mcp_1");
        assertThat(service.exchange(client, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1"))
                .isInstanceOf(ExchangeResult.Denied.class);

        UUID tokenId = UUID.randomUUID();
        OAuthClient longClient = new OAuthClient("mcp_1", null, "A".repeat(122) + "\uD83D\uDE00",
                List.of(REDIRECT), OAuthClient.AUTH_NONE, now);
        AuthorizationCode longRow = new AuthorizationCode(hash, "mcp_1", userId, REDIRECT, CHALLENGE, "mcp",
                now, now.plusSeconds(300), null, null);
        when(codes.redeem(hash, now)).thenReturn(Optional.of(longRow));
        org.mockito.Mockito.reset(issuer);
        org.mockito.Mockito.doReturn(new Issued(tokenId, "pat_raw", now.plusSeconds(3600)))
                .when(issuer).issue(eq(userId), any(), eq("mcp_1"));

        ExchangeResult result = service.exchange(longClient, new ExchangeRequest(rawCode, VERIFIER, REDIRECT), "1.1.1.1");
        assertThat(result).isEqualTo(new ExchangeResult.Granted("pat_raw", 3600, "mcp"));
        verify(codes).markIssued(hash, tokenId);
        verify(issuedTokens).insert(tokenId, "mcp_1", now);

        ArgumentCaptor<String> nameCaptor = ArgumentCaptor.forClass(String.class);
        verify(issuer).issue(eq(userId), nameCaptor.capture(), eq("mcp_1"));
        assertThat(nameCaptor.getValue().length()).isEqualTo(127);
    }

    @Test
    void revokeOnlyRevokesTokensIssuedToClient() {
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        when(issuer.findLive("tok")).thenReturn(Optional.of(new Live(tokenId, userId)));
        when(issuedTokens.issuedTo(tokenId, "mcp_1")).thenReturn(true);

        service.revoke(client, "tok");
        verify(issuer).revoke(userId, tokenId, "mcp_1");

        when(issuedTokens.issuedTo(tokenId, "mcp_1")).thenReturn(false);
        service.revoke(client, "tok");
    }
}
