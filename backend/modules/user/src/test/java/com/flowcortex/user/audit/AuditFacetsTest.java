package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.audit.AdminAudit;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class AuditFacetsTest {

    static class Routes {
        @AdminAudit("settings.update")
        public void updateSettings() {}

        public void health() {}
    }

    @Test
    void collectsActionsAndResourceTypesFromRoutesAndRecordedReads() throws NoSuchMethodException {
        RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
        Routes routes = new Routes();
        Method m1 = Routes.class.getMethod("updateSettings");
        Method m2 = Routes.class.getMethod("health");
        when(mapping.getHandlerMethods()).thenReturn(Map.of(
                RequestMappingInfo.paths("/api/v1/admin/settings").methods(RequestMethod.PATCH).build(),
                new HandlerMethod(routes, m1),
                RequestMappingInfo.paths("/health").methods(RequestMethod.GET).build(),
                new HandlerMethod(routes, m2)));

        AuditFacets facets = new AuditFacets(mapping);

        assertThat(facets.actions()).containsExactly(
                "audit_log.export", "chat_conversation.read", "chat_usage.export", "settings.update", "user.export",
                "user.reveal_identity");
        assertThat(facets.resourceTypes())
                .containsExactly("audit_log", "chat_conversation", "chat_usage", "settings", "user");
    }
}
