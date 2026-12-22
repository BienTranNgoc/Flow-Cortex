package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.flowcortex.user.totp.TotpRequirement;
import com.flowcortex.user.totp.TotpService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class AuthzWebConfigTest {

    @Test
    @SuppressWarnings("unchecked")
    void createsAdminAuthorizationInterceptorBean() {
        AuthzWebConfig config = new AuthzWebConfig();
        CallerFactsLoader loader = mock(CallerFactsLoader.class);
        ObjectProvider<TotpRequirement> req = mock(ObjectProvider.class);
        ObjectProvider<TotpService> totp = mock(ObjectProvider.class);

        assertThat(config.adminAuthorizationInterceptor(loader, req, totp))
                .isInstanceOf(AdminAuthorizationInterceptor.class);
    }
}
