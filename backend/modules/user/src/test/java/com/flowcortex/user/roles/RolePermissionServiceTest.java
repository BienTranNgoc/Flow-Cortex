package com.flowcortex.user.roles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.infrastructure.RoleDetailRow;
import com.flowcortex.user.infrastructure.RoleRepository;
import com.flowcortex.user.roles.RbacMutationSwitch.RbacOperation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class RolePermissionServiceTest {

    private final RoleRepository roles = mock(RoleRepository.class);
    private final RbacMutationSwitch mutationSwitch = mock(RbacMutationSwitch.class);
    private final RolePermissionService service = new RolePermissionService(roles, mutationSwitch);
    private final UUID actor = UUID.randomUUID();

    @Test
    void replacesDistinctKeysWhenVersionMatches() {
        RoleDetailRow role = new RoleDetailRow("SUPPORT", "Support", null, false, true, false, 3);
        when(roles.findDetail("SUPPORT")).thenReturn(Optional.of(role));
        when(roles.bumpVersion("SUPPORT", 3)).thenReturn(Optional.of(4));

        service.replace(actor, "SUPPORT", List.of("user.account.view", "user.account.view"), 3);

        verify(mutationSwitch).requireEnabled(RbacOperation.ROLE_PERMISSIONS_REPLACE, actor);
        verify(roles).replaceKeys("SUPPORT", List.of("user.account.view"));
    }

    @Test
    void abortsWhenSwitchIsOff() {
        doThrow(new LocalizedStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                new LocalizedMessage("rbac.mutationsDisabled")))
                .when(mutationSwitch).requireEnabled(RbacOperation.ROLE_PERMISSIONS_REPLACE, actor);

        assertThatThrownBy(() -> service.replace(actor, "SUPPORT", List.of(), 1))
                .isInstanceOf(LocalizedStatusException.class);
        verifyNoInteractions(roles);
    }

    @Test
    void throwsNotFoundWhenRoleMissing() {
        when(roles.findDetail("MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.replace(actor, "MISSING", List.of(), 1))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void rejectsSuperAdminRole() {
        RoleDetailRow role = new RoleDetailRow("SUPER_ADMIN", "Super Admin", null, true, true, true, 1);
        when(roles.findDetail("SUPER_ADMIN")).thenReturn(Optional.of(role));

        assertThatThrownBy(() -> service.replace(actor, "SUPER_ADMIN", List.of(), 1))
                .isInstanceOf(UnprocessableEntityException.class)
                .satisfies(ex -> assertThat(((UnprocessableEntityException) ex).getCode())
                        .isEqualTo("ROLE_NOT_EDITABLE"));
    }

    @Test
    void rejectsNonStaffRole() {
        RoleDetailRow role = new RoleDetailRow("USER", "User", null, true, false, false, 1);
        when(roles.findDetail("USER")).thenReturn(Optional.of(role));

        assertThatThrownBy(() -> service.replace(actor, "USER", List.of(), 1))
                .isInstanceOf(UnprocessableEntityException.class)
                .satisfies(ex -> assertThat(((UnprocessableEntityException) ex).getCode())
                        .isEqualTo("ROLE_NOT_EDITABLE"));
    }

    @Test
    void rejectsInvalidPermissionKeys() {
        RoleDetailRow role = new RoleDetailRow("SUPPORT", "Support", null, false, true, false, 1);
        when(roles.findDetail("SUPPORT")).thenReturn(Optional.of(role));

        assertThatThrownBy(() -> service.replace(actor, "SUPPORT", List.of("no.such.key"), 1))
                .isInstanceOf(UnprocessableEntityException.class)
                .satisfies(ex -> assertThat(((UnprocessableEntityException) ex).getCode())
                        .isEqualTo("PERMISSION_UNKNOWN"));
    }

    @Test
    void throwsConflictWhenVersionIsStale() {
        RoleDetailRow role = new RoleDetailRow("SUPPORT", "Support", null, false, true, false, 2);
        when(roles.findDetail("SUPPORT")).thenReturn(Optional.of(role));
        when(roles.bumpVersion("SUPPORT", 1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.replace(actor, "SUPPORT", List.of("user.account.view"), 1))
                .isInstanceOf(ConflictException.class);
    }
}
