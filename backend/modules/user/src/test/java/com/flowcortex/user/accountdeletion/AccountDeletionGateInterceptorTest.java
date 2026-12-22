package com.flowcortex.user.accountdeletion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.LocalizedStatusException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class AccountDeletionGateInterceptorTest {

    private final AccountDeletionGate gate = mock(AccountDeletionGate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final AccountDeletionGateInterceptor interceptor = new AccountDeletionGateInterceptor(gate, meters);
    private final HttpServletResponse response = mock(HttpServletResponse.class);

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsErrorDispatchAndExemptPaths() {
        MockHttpServletRequest errorReq = new MockHttpServletRequest("GET", "/api/v1/projects");
        errorReq.setDispatcherType(DispatcherType.ERROR);
        assertThat(interceptor.preHandle(errorReq, response, new Object())).isTrue();

        MockHttpServletRequest exemptReq = new MockHttpServletRequest("POST", "/api/v1/me/account-deletion/cancel");
        assertThat(interceptor.preHandle(exemptReq, response, new Object())).isTrue();
        verifyNoInteractions(gate);
    }

    @Test
    void allowsUnauthenticatedAndNonUuidSubject() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/projects");
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", "pw"));
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();

        Jwt badSub = Jwt.withTokenValue("t").header("alg", "none").subject("not-a-uuid").build();
        JwtAuthenticationToken badAuth = new JwtAuthenticationToken(badSub, List.of());
        SecurityContextHolder.getContext().setAuthentication(badAuth);
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();
        verifyNoInteractions(gate);
    }

    @Test
    void allowsUnheldAuthenticatedCaller() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        when(gate.holds(userId)).thenReturn(false);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/projects");
        assertThat(interceptor.preHandle(req, response, new Object())).isTrue();
    }

    @Test
    void blocksHeldCallerWith403AndIncrementsCounter() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        when(gate.holds(userId)).thenReturn(true);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/projects");
        assertThatThrownBy(() -> interceptor.preHandle(req, response, new Object()))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> assertThat(((LocalizedStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(meters.counter(AccountDeletionGateInterceptor.BLOCKED).count()).isEqualTo(1.0);
    }

    @Test
    void registersInterceptorAndWebConfigBean() {
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration reg = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(reg);
        when(reg.addPathPatterns("/api/v1/**")).thenReturn(reg);

        interceptor.addInterceptors(registry);
        verify(reg).order(-1);

        AccountDeletionGateWebConfig config = new AccountDeletionGateWebConfig();
        assertThat(config.accountDeletionGateInterceptor(gate, meters))
                .isInstanceOf(AccountDeletionGateInterceptor.class);
    }
}
