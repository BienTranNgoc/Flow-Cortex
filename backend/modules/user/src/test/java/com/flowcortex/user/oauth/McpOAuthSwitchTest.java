package com.flowcortex.user.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.application.RateLimit;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class McpOAuthSwitchTest {

    private static McpOAuthProperties props(boolean enabled) {
        return new McpOAuthProperties(enabled, enabled, "https://app.example.com",
                new RateLimit(10, Duration.ofMinutes(1)),
                new RateLimit(10, Duration.ofMinutes(1)),
                Duration.ofHours(1));
    }

    @Test
    void allowsWhenEnabledAndRegistersPaths() {
        McpOAuthSwitch sw = new McpOAuthSwitch(props(true));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", McpOAuthSwitch.METADATA_PATH);
        assertThat(sw.preHandle(req, new MockHttpServletResponse(), new Object())).isTrue();

        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration reg = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(sw)).thenReturn(reg);
        sw.addInterceptors(registry);
        verify(reg).addPathPatterns("/api/v1/oauth/**", McpOAuthSwitch.METADATA_PATH);
    }

    @Test
    void refusesWith503AndSetsNoStoreForTokenAndRevokeWhenDisabled() {
        McpOAuthSwitch sw = new McpOAuthSwitch(props(false));

        MockHttpServletRequest tokenReq = new MockHttpServletRequest("POST", McpOAuthSwitch.TOKEN_PATH);
        MockHttpServletResponse tokenResp = new MockHttpServletResponse();
        assertThatThrownBy(() -> sw.preHandle(tokenReq, tokenResp, new Object()))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(tokenResp.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
        assertThat(tokenResp.getHeader(HttpHeaders.PRAGMA)).isEqualTo("no-cache");

        MockHttpServletRequest revokeReq = new MockHttpServletRequest("POST", McpOAuthSwitch.REVOKE_PATH);
        MockHttpServletResponse revokeResp = new MockHttpServletResponse();
        assertThatThrownBy(() -> sw.preHandle(revokeReq, revokeResp, new Object()))
                .isInstanceOf(LocalizedStatusException.class);
        assertThat(revokeResp.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");

        MockHttpServletRequest metaReq = new MockHttpServletRequest("GET", McpOAuthSwitch.METADATA_PATH);
        MockHttpServletResponse metaResp = new MockHttpServletResponse();
        assertThatThrownBy(() -> sw.preHandle(metaReq, metaResp, new Object()))
                .isInstanceOf(LocalizedStatusException.class);
        assertThat(metaResp.getHeader(HttpHeaders.CACHE_CONTROL)).isNull();
    }
}
