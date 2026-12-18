package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.user.application.RateLimit;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class McpOAuthConfigTest {

    @Test
    void buildsPropertiesSwitchAndRateLimitDefinitions() {
        McpOAuthConfig config = new McpOAuthConfig();
        McpOAuthConfig.Settings settings = new McpOAuthConfig.Settings(
                true,
                new RateLimit(10, Duration.ofMinutes(1)),
                new RateLimit(20, Duration.ofMinutes(1)),
                Duration.ofHours(6));

        McpOAuthProperties props = config.mcpOAuthProperties(settings, true, "https://app.example.com/");
        assertThat(props.enabled()).isTrue();
        assertThat(props.personalAccessTokensEnabled()).isTrue();
        assertThat(props.issuer()).isEqualTo("https://app.example.com");
        assertThat(config.mcpOAuthSwitch(props)).isInstanceOf(McpOAuthSwitch.class);

        OAuthRateLimits limits = new OAuthRateLimits();
        RateLimitDefinition reg = limits.oauthRegisterIp(props);
        RateLimitDefinition tok = limits.oauthTokenIp(props);
        assertThat(reg.name()).isEqualTo(OAuthRateLimits.REGISTER_IP);
        assertThat(reg.capacity()).isEqualTo(10);
        assertThat(tok.name()).isEqualTo(OAuthRateLimits.TOKEN_IP);
        assertThat(tok.capacity()).isEqualTo(20);
    }
}
