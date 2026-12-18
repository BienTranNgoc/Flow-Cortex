package com.flowcortex.user.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingChange;
import com.flowcortex.settings.api.SettingDescription;
import com.flowcortex.settings.api.SettingScope;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.accounts.AdminRbacRuntimeController.RbacRuntime;
import com.flowcortex.user.accounts.AdminRbacRuntimeController.RbacRuntimeUpdate;
import com.flowcortex.user.accounts.AdminRolesController.CreateRoleRequest;
import com.flowcortex.user.accounts.AdminRolesController.ReplacePermissionsRequest;
import com.flowcortex.user.accounts.AdminRolesController.UpdateRoleRequest;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.roles.RbacRuntimeSettings;
import com.flowcortex.user.roles.RolePermissionService;
import com.flowcortex.user.roles.RoleService;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.node.BooleanNode;

class AdminRolesAndRuntimeControllerTest {

    @Test
    void adminRolesControllerDelegatesAllEndpoints() {
        AdminRoleService roleService = mock(AdminRoleService.class);
        RoleService roles = mock(RoleService.class);
        RolePermissionService rolePermissions = mock(RolePermissionService.class);
        AdminRolesController controller = new AdminRolesController(roleService, roles, rolePermissions);

        UUID callerId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(callerId.toString()).build();
        RoleResponse role = new RoleResponse("CUSTOM", "Custom", "Desc", false, true, false,
                List.of(Permission.USER_ACCOUNT_VIEW), 0, 0);
        PermissionCatalogEntry entry = PermissionCatalogEntry.of(Permission.USER_ACCOUNT_VIEW);

        when(roleService.listRoles()).thenReturn(List.of(role));
        assertThat(controller.list()).isEqualTo(ResponseEntity.ok(List.of(role)));

        when(roleService.getRole("CUSTOM")).thenReturn(role);
        assertThat(controller.get("CUSTOM")).isEqualTo(ResponseEntity.ok(role));

        when(roleService.catalog()).thenReturn(List.of(entry));
        assertThat(controller.catalog()).isEqualTo(ResponseEntity.ok(List.of(entry)));

        when(roles.create(callerId, "Custom", "Desc", List.of("user.account.view"))).thenReturn("CUSTOM");
        ResponseEntity<RoleResponse> created = controller.create(jwt,
                new CreateRoleRequest("Custom", "Desc", List.of("user.account.view")));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/admin/roles/CUSTOM"));
        assertThat(created.getBody()).isEqualTo(role);

        ResponseEntity<RoleResponse> updated = controller.update(jwt, "CUSTOM",
                new UpdateRoleRequest("Custom2", "Desc2"));
        verify(roles).update(callerId, "CUSTOM", "Custom2", "Desc2");
        assertThat(updated).isEqualTo(ResponseEntity.ok(role));

        ResponseEntity<Void> deleted = controller.delete(jwt, "CUSTOM");
        verify(roles).delete(callerId, "CUSTOM");
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<RoleResponse> replaced = controller.replacePermissions(jwt, "CUSTOM",
                new ReplacePermissionsRequest(List.of("user.account.view"), 0));
        verify(rolePermissions).replace(callerId, "CUSTOM", List.of("user.account.view"), 0);
        assertThat(replaced).isEqualTo(ResponseEntity.ok(role));
    }

    @Test
    void adminRbacRuntimeControllerGetAndUpdate() {
        Settings settings = mock(Settings.class);
        UserDirectory users = mock(UserDirectory.class);
        AdminRbacRuntimeController controller = new AdminRbacRuntimeController(settings, users);

        SettingDescription desc = mock(SettingDescription.class);
        when(desc.effective()).thenReturn(Boolean.TRUE);
        when(desc.source()).thenReturn(SettingSource.DEFAULT);
        when(desc.configured()).thenReturn(null);
        when(desc.stored()).thenReturn(Boolean.TRUE);

        when(settings.describe(RbacRuntimeSettings.MUTATIONS_ENABLED.name(), SettingScope.RBAC_RUNTIME))
                .thenReturn(Optional.of(desc));
        when(settings.lastChange(RbacRuntimeSettings.MUTATIONS_ENABLED)).thenReturn(Optional.empty());

        RbacRuntime initial = controller.get();
        assertThat(initial.mutationsEnabled()).isTrue();
        assertThat(initial.updatedBy()).isNull();

        UUID actor = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(actor.toString()).build();
        Instant changedAt = Instant.parse("2026-10-14T00:00:00Z");
        SettingDescription written = mock(SettingDescription.class);
        when(written.effective()).thenReturn(Boolean.FALSE);
        when(written.source()).thenReturn(SettingSource.STORED);
        when(written.configured()).thenReturn(Boolean.FALSE);
        when(settings.write(RbacRuntimeSettings.MUTATIONS_ENABLED.name(), SettingScope.RBAC_RUNTIME,
                BooleanNode.valueOf(false), actor, "incident")).thenReturn(written);
        when(settings.lastChange(RbacRuntimeSettings.MUTATIONS_ENABLED))
                .thenReturn(Optional.of(new SettingChange(actor, changedAt)));
        when(users.findEmailsByIds(List.of(actor))).thenReturn(Map.of(actor, "admin@example.com"));

        RbacRuntime updated = controller.update(jwt, new RbacRuntimeUpdate(false, "incident"));
        assertThat(updated.mutationsEnabled()).isFalse();
        assertThat(updated.updatedBy()).isEqualTo("admin@example.com");
        assertThat(updated.updatedAt()).isEqualTo(changedAt);

        when(desc.stored()).thenReturn(Boolean.FALSE);
        when(settings.write(RbacRuntimeSettings.MUTATIONS_ENABLED.name(), SettingScope.RBAC_RUNTIME,
                BooleanNode.valueOf(false), actor, "same")).thenReturn(written);
        assertThat(controller.update(jwt, new RbacRuntimeUpdate(false, "same")).mutationsEnabled()).isFalse();

        when(settings.describe(RbacRuntimeSettings.MUTATIONS_ENABLED.name(), SettingScope.RBAC_RUNTIME))
                .thenReturn(Optional.empty());
        assertThatThrownBy(controller::get).isInstanceOf(IllegalStateException.class);
    }
}
