package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.AuthenticatedOnly;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.security.authz.RequireAnyPermission;
import com.flowcortex.shared.security.authz.RequirePermission;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class AuthzStartupCheckTest {

    @SuppressWarnings("unused")
    static class SampleController {
        @RequireAnyPermission(Permission.USER_ACCOUNT_VIEW)
        public void anyOf() {}

        @RequirePermission(Permission.USER_ACCOUNT_UPDATE)
        public void allOf() {}

        @AuthenticatedOnly
        public void superAdmin() {}

        public void unguarded() {}
    }

    private final RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuthzStartupCheck check = new AuthzStartupCheck(mapping, jdbc);

    @Test
    void passesWhenAllGovernedRoutesHaveValidPostures() throws Exception {
        Method anyOf = SampleController.class.getMethod("anyOf");
        Method allOf = SampleController.class.getMethod("allOf");
        Method superAdmin = SampleController.class.getMethod("superAdmin");
        SampleController bean = new SampleController();

        when(mapping.getHandlerMethods()).thenReturn(Map.of(
                RequestMappingInfo.paths("/api/v1/admin/a").methods(RequestMethod.GET).build(),
                new HandlerMethod(bean, anyOf),
                RequestMappingInfo.paths("/api/v1/admin/b").methods(RequestMethod.POST).build(),
                new HandlerMethod(bean, allOf),
                RequestMappingInfo.paths("/api/v1/admin/c").build(),
                new HandlerMethod(bean, superAdmin)));
        when(jdbc.queryForList("SELECT key FROM permission", String.class))
                .thenReturn(List.of(Permission.USER_ACCOUNT_VIEW.key(), Permission.USER_ACCOUNT_UPDATE.key()));

        assertThatCode(check::verify).doesNotThrowAnyException();
    }

    @Test
    void throwsIllegalStateWhenGovernedRouteHasNoPosture() throws Exception {
        Method unguarded = SampleController.class.getMethod("unguarded");
        SampleController bean = new SampleController();

        when(mapping.getHandlerMethods()).thenReturn(Map.of(
                RequestMappingInfo.paths("/api/v1/admin/open").methods(RequestMethod.GET).build(),
                new HandlerMethod(bean, unguarded)));
        when(jdbc.queryForList("SELECT key FROM permission", String.class)).thenReturn(List.of());

        assertThatThrownBy(check::verify)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("/api/v1/admin/open");
    }
}
