package com.flowcortex.user.phone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.DispatcherType;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class PhoneGateInterceptorTest {

    private final PhoneGate gate = mock(PhoneGate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final PhoneTelemetry telemetry = new PhoneTelemetry(meters);
    private final PhoneGateInterceptor interceptor = new PhoneGateInterceptor(gate, telemetry);
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void registersOnApiV1PathPattern() {
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(registration);

        interceptor.addInterceptors(registry);

        verify(registry).addInterceptor(interceptor);
        verify(registration).addPathPatterns("/api/v1/**");
    }

    @Test
    void allowsErrorDispatcherAndExemptPaths() {
        MockHttpServletRequest errorReq = new MockHttpServletRequest("GET", "/api/v1/workflows");
        errorReq.setDispatcherType(DispatcherType.ERROR);
        assertThat(interceptor.preHandle(errorReq, response, new Object())).isTrue();

        MockHttpServletRequest exemptReq = new MockHttpServletRequest("GET", "/api/v1/me/phone");
        assertThat(interceptor.preHandle(exemptReq, response, new Object())).isTrue();
    }

    @Test
    void allowsUnauthenticatedOrInvalidSubjectRequests() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/workflows");
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();

        Jwt badSubJwt = Jwt.withTokenValue("t").header("alg", "none").subject("not-a-uuid").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(badSubJwt, List.of()));
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();

        JwtAuthenticationToken unauth = new JwtAuthenticationToken(
                Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build());
        unauth.setAuthenticated(false);
        SecurityContextHolder.getContext().setAuthentication(unauth);
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();
    }

    @Test
    void blocksHeldCallerAndAllowsVerifiedCaller() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/workflows");

        when(gate.holds(userId)).thenReturn(false);
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();

        when(gate.holds(userId)).thenReturn(true);
        assertThatThrownBy(() -> interceptor.preHandle(req, response, new Object()))
                .isInstanceOf(PhoneVerificationRequiredException.class);
        assertThat(meters.counter(PhoneTelemetry.GATE_BLOCKED).count()).isEqualTo(1.0);
    }
}
