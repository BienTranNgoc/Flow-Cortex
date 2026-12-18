package com.flowcortex.user.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AdminAuditWebConfigTest {

    @Test
    void createsInterceptorBean() {
        AdminAuditWebConfig config = new AdminAuditWebConfig();
        AdminAuditInterceptor interceptor = config.adminAuditInterceptor(
                mock(JdbcAdminAuditWriter.class),
                mock(AdminAuditActorReader.class),
                JsonMapper.builder().build());

        assertThat(interceptor).isNotNull();
    }
}
