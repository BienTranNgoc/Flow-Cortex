package com.flowcortex.user.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.infrastructure.RoleDetailRow;
import com.flowcortex.user.infrastructure.RoleRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdminRoleServiceTest {

    private RoleRepository roles;
    private AdminRoleService service;

    @BeforeEach
    void setUp() {
        roles = mock(RoleRepository.class);
        service = new AdminRoleService(roles);
    }

    @Test
    void listRolesMapsSuperAdminAndStaffRolesAndIgnoresUnknownKeys() {
        RoleDetailRow admin = new RoleDetailRow("ADMIN", "Admin", "Super", true, false, true, 1);
        RoleDetailRow support = new RoleDetailRow("SUPPORT", "Support", null, false, true, false, 2);
        when(roles.keysByRole()).thenReturn(Map.of(
                "SUPPORT", List.of(Permission.USER_ACCOUNT_VIEW.key(), "unknown.key")));
        when(roles.holderCounts()).thenReturn(Map.of("ADMIN", 2));
        when(roles.findAllDetails()).thenReturn(List.of(admin, support));

        List<RoleResponse> result = service.listRoles();

        assertThat(result).hasSize(2);
        assertThat(result.get(0).permissions()).hasSize(Permission.values().length);
        assertThat(result.get(0).accountCount()).isEqualTo(2);
        assertThat(result.get(1).permissions()).containsExactly(Permission.USER_ACCOUNT_VIEW);
        assertThat(result.get(1).accountCount()).isZero();
    }

    @Test
    void getRoleReturnsDetailOrThrowsNotFound() {
        RoleDetailRow support = new RoleDetailRow("SUPPORT", "Support", "Help", false, true, false, 3);
        when(roles.findDetail("SUPPORT")).thenReturn(Optional.of(support));
        when(roles.keysByRole()).thenReturn(Map.of("SUPPORT", List.of(Permission.USER_ACCOUNT_VIEW.key())));
        when(roles.holderCount("SUPPORT")).thenReturn(4);

        RoleResponse response = service.getRole("SUPPORT");
        assertThat(response.code()).isEqualTo("SUPPORT");
        assertThat(response.accountCount()).isEqualTo(4);
        assertThat(response.permissions()).containsExactly(Permission.USER_ACCOUNT_VIEW);

        when(roles.findDetail("MISSING")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRole("MISSING")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void catalogReturnsAllPermissionsInOrder() {
        List<PermissionCatalogEntry> catalog = service.catalog();
        assertThat(catalog).hasSize(Permission.values().length);
        assertThat(catalog.get(0).key()).isEqualTo(Permission.values()[0]);
        assertThat(catalog.get(0).module()).isEqualTo(Permission.values()[0].module());
    }
}
