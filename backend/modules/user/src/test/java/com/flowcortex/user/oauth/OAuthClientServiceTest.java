package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.user.application.OpaqueTokens;
import com.flowcortex.user.oauth.ClientCredentials.Credentials;
import com.flowcortex.user.oauth.ClientRegistrationRules.Valid;
import com.flowcortex.user.oauth.OAuthClientService.Registered;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OAuthClientServiceTest {

    private final OAuthClientRepository repo = mock(OAuthClientRepository.class);
    private final Instant now = Instant.parse("2026-03-01T10:00:00Z");
    private final OAuthClientService service = new OAuthClientService(repo, Clock.fixed(now, ZoneOffset.UTC));

    @Test
    void registerGeneratesSecretForConfidentialAndOmitsForPublic() {
        when(repo.save(any(OAuthClient.class))).thenAnswer(inv -> inv.getArgument(0));

        Registered confidential = service.register(new Valid(
                "Claude", List.of("http://127.0.0.1/cb"), OAuthClient.AUTH_POST));
        assertThat(confidential.secret()).isNotNull();
        assertThat(confidential.client().clientId()).startsWith("mcp_");
        assertThat(confidential.client().secretHash()).isEqualTo(OpaqueTokens.hash(confidential.secret()));
        verify(repo).save(confidential.client());

        Registered pub = service.register(new Valid(
                "Public", List.of("http://127.0.0.1/cb"), OAuthClient.AUTH_NONE));
        assertThat(pub.secret()).isNull();
        assertThat(pub.client().secretHash()).isNull();
    }

    @Test
    void findAndAuthenticateVerifyCredentials() {
        assertThat(service.find(null)).isEmpty();

        String rawSecret = "secret-123";
        OAuthClient client = new OAuthClient("mcp_1", OpaqueTokens.hash(rawSecret), "Claude",
                List.of("http://127.0.0.1/cb"), OAuthClient.AUTH_POST, now);
        when(repo.findById("mcp_1")).thenReturn(Optional.of(client));

        assertThat(service.authenticate(new Credentials("mcp_1", rawSecret, false)))
                .contains(client);
        assertThat(service.authenticate(new Credentials("mcp_1", "wrong", false)))
                .isEmpty();
    }
}
