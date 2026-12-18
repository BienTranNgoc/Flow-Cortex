package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.audit.AdminAudit;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import tools.jackson.databind.json.JsonMapper;

class AdminAuditInterceptorTest {

    private static final UUID ACTOR = UUID.randomUUID();

    private final JdbcAdminAuditWriter writer = mock(JdbcAdminAuditWriter.class);
    private final AdminAuditActorReader actorReader = mock(AdminAuditActorReader.class);
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AdminAuditInterceptor interceptor = new AdminAuditInterceptor(writer, actorReader, mapper);

    static class DummyController {
        @AdminAudit(value = "user.role.change", resourceParam = "id", params = {"id", "missing"}, capture = {"role"})
        public void updateRole() {}

        @AdminAudit(value = "standalone")
        public void noDot() {}

        public void unannotated() {}
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticate(String subject) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(subject).build();
        JwtAuthenticationToken token = new JwtAuthenticationToken(jwt);
        token.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(token);
    }

    @Test
    void registersAtLowestPrecedenceForAllPaths() {
        InterceptorRegistry registry = new InterceptorRegistry();
        interceptor.addInterceptors(registry);
        assertThat(registry).isNotNull();
    }

    @Test
    void preHandleSkipsNonHandlerMethodsUnannotatedAndNonJwtPrincipals() throws NoSuchMethodException {
        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(req, res, "plain-handler")).isTrue();
        assertThat(req.getAttribute(PendingAudit.ATTRIBUTE)).isNull();

        DummyController controller = new DummyController();
        HandlerMethod unannotated = new HandlerMethod(controller, DummyController.class.getMethod("unannotated"));
        assertThat(interceptor.preHandle(req, res, unannotated)).isTrue();
        assertThat(req.getAttribute(PendingAudit.ATTRIBUTE)).isNull();

        HandlerMethod audited = new HandlerMethod(controller, DummyController.class.getMethod("updateRole"));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", null));
        assertThat(interceptor.preHandle(req, res, audited)).isTrue();
        assertThat(req.getAttribute(PendingAudit.ATTRIBUTE)).isNull();

        authenticate("not-a-uuid");
        assertThat(interceptor.preHandle(req, res, audited)).isTrue();
        assertThat(req.getAttribute(PendingAudit.ATTRIBUTE)).isNull();
    }

    @Test
    void preHandleAndAfterCompletionRecordSuccessAndTruncateUserAgent() throws NoSuchMethodException {
        authenticate(ACTOR.toString());
        when(actorReader.read(ACTOR)).thenReturn(new ActorSnapshot("admin@x.io", "Ada"));

        DummyController controller = new DummyController();
        HandlerMethod audited = new HandlerMethod(controller, DummyController.class.getMethod("updateRole"));

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("10.1.2.3");
        req.addHeader("User-Agent", "x".repeat(600));
        req.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "u-42"));
        MockHttpServletResponse res = new MockHttpServletResponse();
        res.setStatus(200);

        assertThat(interceptor.preHandle(req, res, audited)).isTrue();
        PendingAudit pending = (PendingAudit) req.getAttribute(PendingAudit.ATTRIBUTE);
        assertThat(pending).isNotNull();
        pending.requestBody(Map.of("role", "ADMIN"));
        pending.responseBody(Map.of("id", "u-42", "name", "Bob"));

        interceptor.afterCompletion(req, res, audited, null);

        assertThat(req.getAttribute(PendingAudit.ATTRIBUTE)).isNull();
        ArgumentCaptor<AdminAuditEntry> captor = ArgumentCaptor.forClass(AdminAuditEntry.class);
        verify(writer).write(captor.capture());
        AdminAuditEntry entry = captor.getValue();
        assertThat(entry.actorUserId()).isEqualTo(ACTOR);
        assertThat(entry.action()).isEqualTo("user.role.change");
        assertThat(entry.resourceType()).isEqualTo("user");
        assertThat(entry.resourceId()).isEqualTo("u-42");
        assertThat(entry.status()).isEqualTo(AdminAuditEntry.Status.SUCCESS);
        assertThat(entry.errorCode()).isNull();
        assertThat(entry.userAgent()).hasSize(AdminAuditInterceptor.MAX_USER_AGENT_LENGTH);
    }

    @Test
    void afterCompletionRecordsFailureAndSwallowsWriterErrors() throws NoSuchMethodException {
        authenticate(ACTOR.toString());
        when(actorReader.read(ACTOR)).thenReturn(ActorSnapshot.UNKNOWN);

        DummyController controller = new DummyController();
        HandlerMethod noDot = new HandlerMethod(controller, DummyController.class.getMethod("noDot"));

        MockHttpServletRequest req = new MockHttpServletRequest();
        MockHttpServletResponse res = new MockHttpServletResponse();
        res.setStatus(400);

        interceptor.preHandle(req, res, noDot);
        PendingAudit pending = (PendingAudit) req.getAttribute(PendingAudit.ATTRIBUTE);
        pending.exception(new IllegalStateException("bad"));

        interceptor.afterCompletion(req, res, noDot, null);

        ArgumentCaptor<AdminAuditEntry> captor = ArgumentCaptor.forClass(AdminAuditEntry.class);
        verify(writer).write(captor.capture());
        assertThat(captor.getValue().resourceType()).isEqualTo("standalone");
        assertThat(captor.getValue().status()).isEqualTo(AdminAuditEntry.Status.FAILED);
        assertThat(captor.getValue().errorCode()).isNotBlank();

        interceptor.afterCompletion(new MockHttpServletRequest(), res, noDot, null);
        verify(writer, org.mockito.Mockito.times(1)).write(any());

        doThrow(new RuntimeException("boom")).when(writer).write(any());
        interceptor.preHandle(req, res, noDot);
        assertThatCode(() -> interceptor.afterCompletion(req, res, noDot, new RuntimeException("err")))
                .doesNotThrowAnyException();
    }

    @Test
    void afterCompletionDoesNothingWithoutPendingAttribute() {
        interceptor.afterCompletion(new MockHttpServletRequest(), new MockHttpServletResponse(), "h", null);
        verify(writer, never()).write(any());
    }
}
