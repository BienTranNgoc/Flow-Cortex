package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.flowcortex.shared.web.audit.AdminAudit;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class AdminAuditBodyAdviceTest {

    private final AdminAuditBodyAdvice advice = new AdminAuditBodyAdvice();

    static class SampleController {
        @AdminAudit("user.update")
        String audited(String body) {
            return body;
        }

        String plain(String body) {
            return body;
        }
    }

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void supportsOnlyMethodsAnnotatedWithAdminAudit() throws NoSuchMethodException {
        Method audited = SampleController.class.getDeclaredMethod("audited", String.class);
        Method plain = SampleController.class.getDeclaredMethod("plain", String.class);

        MethodParameter auditedParam = new MethodParameter(audited, 0);
        MethodParameter plainParam = new MethodParameter(plain, 0);
        MethodParameter auditedReturn = new MethodParameter(audited, -1);
        MethodParameter plainReturn = new MethodParameter(plain, -1);

        assertThat(advice.supports(auditedParam, String.class, StringHttpMessageConverter.class)).isTrue();
        assertThat(advice.supports(plainParam, String.class, StringHttpMessageConverter.class)).isFalse();
        assertThat(advice.supports(auditedReturn, StringHttpMessageConverter.class)).isTrue();
        assertThat(advice.supports(plainReturn, StringHttpMessageConverter.class)).isFalse();
    }

    @Test
    void passesInputAndEmptyBodyThroughUnchanged() throws Exception {
        Method audited = SampleController.class.getDeclaredMethod("audited", String.class);
        MethodParameter param = new MethodParameter(audited, 0);
        HttpInputMessage input = new MockHttpInputMessage(new byte[0]);

        assertThat(advice.beforeBodyRead(input, param, String.class, StringHttpMessageConverter.class))
                .isSameAs(input);
        assertThat(advice.handleEmptyBody("empty", input, param, String.class, StringHttpMessageConverter.class))
                .isEqualTo("empty");
    }

    @Test
    void capturesRequestAndResponseBodiesIntoPendingAudit() throws NoSuchMethodException {
        Method audited = SampleController.class.getDeclaredMethod("audited", String.class);
        MethodParameter param = new MethodParameter(audited, 0);
        MethodParameter ret = new MethodParameter(audited, -1);
        PendingAudit pending = new PendingAudit(audited.getAnnotation(AdminAudit.class),
                UUID.randomUUID(), ActorSnapshot.UNKNOWN, "127.0.0.1", "ua", Map.of());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(PendingAudit.ATTRIBUTE, pending);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        Object reqBody = advice.afterBodyRead("req-body", new MockHttpInputMessage(new byte[0]),
                param, String.class, StringHttpMessageConverter.class);
        ServerHttpRequest serverReq = mock(ServerHttpRequest.class);
        ServerHttpResponse serverRes = mock(ServerHttpResponse.class);
        Object resBody = advice.beforeBodyWrite("res-body", ret, MediaType.APPLICATION_JSON,
                StringHttpMessageConverter.class, serverReq, serverRes);

        assertThat(reqBody).isEqualTo("req-body");
        assertThat(resBody).isEqualTo("res-body");
        assertThat(pending.requestBody()).isEqualTo("req-body");
        assertThat(pending.responseBody()).isEqualTo("res-body");
    }

    @Test
    void ignoresMissingRequestAttributesOrWrongAttributeType() throws NoSuchMethodException {
        Method audited = SampleController.class.getDeclaredMethod("audited", String.class);
        MethodParameter param = new MethodParameter(audited, 0);
        MethodParameter ret = new MethodParameter(audited, -1);

        assertThat(advice.afterBodyRead("a", new MockHttpInputMessage(new byte[0]),
                param, String.class, StringHttpMessageConverter.class)).isEqualTo("a");
        assertThat(advice.beforeBodyWrite("b", ret, MediaType.APPLICATION_JSON,
                StringHttpMessageConverter.class, mock(ServerHttpRequest.class),
                mock(ServerHttpResponse.class))).isEqualTo("b");

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(PendingAudit.ATTRIBUTE, "not-a-pending-audit");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertThat(advice.afterBodyRead("a", new MockHttpInputMessage(new byte[0]),
                param, String.class, StringHttpMessageConverter.class)).isEqualTo("a");
        assertThat(advice.beforeBodyWrite("b", ret, MediaType.APPLICATION_JSON,
                StringHttpMessageConverter.class, mock(ServerHttpRequest.class),
                mock(ServerHttpResponse.class))).isEqualTo("b");
    }
}
