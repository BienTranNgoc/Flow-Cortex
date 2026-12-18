package com.flowcortex.user.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.domain.Role;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class RolePermissionsTest {

    @Test
    void mapsKnownKeysAndSkipsUnknownKeys() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        RolePermissions rolePermissions = new RolePermissions(jdbc);
        when(jdbc.queryForList("SELECT permission_key FROM role_permission WHERE role_code = ?",
                String.class, "SUPPORT"))
                .thenReturn(List.of("user.account.view", "unknown.key"));

        assertThat(rolePermissions.keysOf(Role.of("SUPPORT")))
                .containsExactly(Permission.USER_ACCOUNT_VIEW);
    }
}
