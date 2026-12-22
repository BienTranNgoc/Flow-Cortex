package com.flowcortex.user.pat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.PersonalAccessTokenAuthenticator;
import com.flowcortex.shared.web.GlobalExceptionHandler;
import com.flowcortex.shared.web.LocalizedStatusException;
import jakarta.servlet.DispatcherType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

class PatControllerAndWebTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void controllerListCreateAndRevoke() {
        PersonalAccessTokenService service = mock(PersonalAccessTokenService.class);
        PersonalAccessTokenController controller = new PersonalAccessTokenController(service);
        UUID userId = UUID.randomUUID();
        UUID tokenId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "none").subject(userId.toString()).build();

        when(service.list(userId)).thenReturn(List.of(
                new PersonalAccessTokenService.TokenSummary(tokenId, "ci", NOW, NOW.plusSeconds(60), null, false)));
        List<PersonalAccessTokenController.ApiTokenView> listed = controller.list(jwt);
        assertThat(listed).hasSize(1);
        assertThat(listed.getFirst().id()).isEqualTo(tokenId);

        PersonalAccessToken token = new PersonalAccessToken(tokenId, userId, "ci", "hash", NOW, NOW.plusSeconds(60));
        when(service.create(eq(userId), eq("ci"), eq(7), eq("proof"), eq("10.0.0.1"), eq("a".repeat(512)),
                eq(false))).thenReturn(new PersonalAccessTokenService.CreatedToken(token, "fc_pat_raw"));

        PersonalAccessTokenController.CreateApiTokenRequest reqBody =
                new PersonalAccessTokenController.CreateApiTokenRequest();
        reqBody.setName("ci");
        reqBody.setExpiresInDays(7);
        reqBody.setStepUpProof("proof");

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.0.0.1");
        req.addHeader(HttpHeaders.USER_AGENT, "a".repeat(600));

        ResponseEntity<PersonalAccessTokenController.CreatedApiToken> created =
                controller.create(jwt, reqBody, req);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().token()).isEqualTo("fc_pat_raw");

        MockHttpServletRequest revokeReq = new MockHttpServletRequest();
        revokeReq.setRemoteAddr("10.0.0.1");
        ResponseEntity<Void> revoked = controller.revoke(jwt, tokenId, revokeReq);
        assertThat(revoked.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).revoke(userId, tokenId, "10.0.0.1", null);

        MockHttpServletRequest shortUaReq = new MockHttpServletRequest();
        shortUaReq.setRemoteAddr("10.0.0.1");
        shortUaReq.addHeader(HttpHeaders.USER_AGENT, "curl/8.0");
        controller.revoke(jwt, tokenId, shortUaReq);
        verify(service).revoke(userId, tokenId, "10.0.0.1", "curl/8.0");
    }

    @Test
    void routeInterceptorEnforcesPatAllowlist() throws NoSuchMethodException {
        PatRouteInterceptor interceptor = new PatRouteInterceptor();
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(interceptor)).thenReturn(registration);
        interceptor.addInterceptors(registry);
        verify(registration).order(Ordered.HIGHEST_PRECEDENCE);

        HandlerMethod handler = new HandlerMethod(new Object(), Object.class.getMethod("toString"));
        MockHttpServletResponse res = new MockHttpServletResponse();

        MockHttpServletRequest errReq = new MockHttpServletRequest();
        errReq.setDispatcherType(DispatcherType.ERROR);
        assertThat(interceptor.preHandle(errReq, res, handler)).isTrue();

        MockHttpServletRequest nonHandlerReq = new MockHttpServletRequest();
        assertThat(interceptor.preHandle(nonHandlerReq, res, new Object())).isTrue();

        MockHttpServletRequest noAuthReq = new MockHttpServletRequest();
        assertThat(interceptor.preHandle(noAuthReq, res, handler)).isTrue();

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", "pw"));
        assertThat(interceptor.preHandle(noAuthReq, res, handler)).isTrue();

        Jwt sessionJwt = Jwt.withTokenValue("tok").header("alg", "none").subject("u").build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(sessionJwt, "tok"));
        assertThat(interceptor.preHandle(noAuthReq, res, handler)).isTrue();

        Jwt patJwt = Jwt.withTokenValue("tok").header("alg", "none").subject("u")
                .claim(PersonalAccessTokenAuthenticator.AUTH_CLAIM, PersonalAccessTokenAuthenticator.AUTH_PAT)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(patJwt, "tok"));

        MockHttpServletRequest allowedReq = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        allowedReq.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/auth/me");
        assertThat(interceptor.preHandle(allowedReq, res, handler)).isTrue();

        MockHttpServletRequest deniedReq = new MockHttpServletRequest("POST", "/api/v1/me/api-tokens");
        deniedReq.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/me/api-tokens");
        assertThatThrownBy(() -> interceptor.preHandle(deniedReq, res, handler))
                .isInstanceOf(PatNotAllowedException.class);
    }

    @Test
    void patAccessDeniedAdviceHandlesPatAndNonPat() throws Exception {
        GlobalExceptionHandler global = mock(GlobalExceptionHandler.class);
        PatAccessDeniedAdvice advice = new PatAccessDeniedAdvice(global);
        MockHttpServletRequest req = new MockHttpServletRequest();

        ProblemDetail forbidden = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
        AccessDeniedException denied = new AccessDeniedException("no");
        when(global.handleAccessDenied(denied, req)).thenReturn(forbidden);

        assertThat(advice.handleAccessDenied(denied, req).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        Jwt sessionJwt = Jwt.withTokenValue("tok").header("alg", "none").subject("u").build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(sessionJwt, "tok"));
        assertThat(advice.handleAccessDenied(denied, req).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        Jwt patJwt = Jwt.withTokenValue("tok").header("alg", "none").subject("u")
                .claim(PersonalAccessTokenAuthenticator.AUTH_CLAIM, PersonalAccessTokenAuthenticator.AUTH_PAT)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(patJwt, "tok"));
        when(global.handleException(any(PatNotAllowedException.class), any()))
                .thenReturn(ResponseEntity.status(HttpStatus.FORBIDDEN).body(forbidden));
        assertThat(advice.handleAccessDenied(denied, req).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        BadCredentialsException authEx = new BadCredentialsException("bad");
        when(global.handleUnauthenticated(authEx, req)).thenReturn(ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED));
        assertThat(advice.handleUnauthenticated(authEx, req).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void switchPropertiesAndEntityDefaultConstructor() {
        assertThatThrownBy(() -> new PersonalAccessTokenProperties(true, 5, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PersonalAccessTokenProperties(true, 5, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PersonalAccessTokenProperties(true, 5, null).defaultLifetime()).isNull();

        PersonalAccessTokenSwitch offSwitch = new PersonalAccessTokenSwitch(
                new PersonalAccessTokenProperties(false, 5, Duration.ofDays(30)));
        InterceptorRegistry registry = mock(InterceptorRegistry.class);
        InterceptorRegistration registration = mock(InterceptorRegistration.class);
        when(registry.addInterceptor(offSwitch)).thenReturn(registration);
        offSwitch.addInterceptors(registry);
        verify(registration).addPathPatterns("/api/v1/me/api-tokens", "/api/v1/me/api-tokens/**");

        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThatThrownBy(() -> offSwitch.preHandle(req, res, new Object()))
                .isInstanceOf(LocalizedStatusException.class);

        PersonalAccessTokenSwitch onSwitch = new PersonalAccessTokenSwitch(
                new PersonalAccessTokenProperties(true, 5, Duration.ofDays(30)));
        assertThat(onSwitch.preHandle(req, res, new Object())).isTrue();

        PersonalAccessToken empty = new PersonalAccessToken();
        assertThat(empty.getRevokedAt()).isNull();
    }
}
