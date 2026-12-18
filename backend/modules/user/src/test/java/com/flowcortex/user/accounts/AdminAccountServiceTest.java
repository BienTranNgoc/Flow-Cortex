package com.flowcortex.user.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.user.application.AccountCredentials;
import com.flowcortex.user.application.ConstraintViolations;
import com.flowcortex.user.application.RegistrationOwnerGuard;
import com.flowcortex.user.application.RoleCatalog;
import com.flowcortex.user.application.SuperAdminInvariant;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import com.flowcortex.user.infrastructure.AppUserRepository;
import com.flowcortex.user.infrastructure.RoleRow;
import com.flowcortex.user.roles.RbacMutationSwitch;
import com.flowcortex.user.roles.RbacMutationSwitch.RbacOperation;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class AdminAccountServiceTest {

    private AppUserRepository users;
    private SuperAdminInvariant superAdminInvariant;
    private RegistrationOwnerGuard registrationOwnerGuard;
    private RoleCatalog roleCatalog;
    private AccountCredentials accountCredentials;
    private RbacMutationSwitch mutationSwitch;
    private AdminAccountService service;

    @BeforeEach
    void setUp() {
        users = mock(AppUserRepository.class);
        superAdminInvariant = mock(SuperAdminInvariant.class);
        registrationOwnerGuard = mock(RegistrationOwnerGuard.class);
        roleCatalog = mock(RoleCatalog.class);
        accountCredentials = mock(AccountCredentials.class);
        mutationSwitch = mock(RbacMutationSwitch.class);
        service = new AdminAccountService(users, superAdminInvariant, registrationOwnerGuard, roleCatalog,
                accountCredentials, mutationSwitch);
    }

    @Test
    void listReturnsEmptyWhenRoleFilterMatchesNoAdminRole() {
        when(roleCatalog.adminRoles()).thenReturn(List.of(new RoleRow("ADMIN", "Admin", true, false, true)));
        PageView<AdminAccountResponse> result = service.list("MEMBER", null, 0, 20);
        assertThat(result.items()).isEmpty();
        assertThat(result.total()).isZero();
    }

    @Test
    void listSearchesWithEscapedQueryAndMapsRoleNames() {
        UUID id = UUID.randomUUID();
        AppUser admin = new AppUser(id, id, "a@example.com", "h", "Alice", Role.ADMIN, UserStatus.ACTIVE);
        when(roleCatalog.adminRoles()).thenReturn(List.of(
                new RoleRow("ADMIN", "Admin", true, false, true),
                new RoleRow("SUPPORT", "Support", false, true, false)));
        when(roleCatalog.names()).thenReturn(Map.of("ADMIN", "Super Admin"));
        when(users.searchByRoles(eq(Set.of(Role.ADMIN)), eq("%a!%b!_c!!%"), eq(PageRequest.of(0, 10))))
                .thenReturn(new PageImpl<>(List.of(admin)));

        PageView<AdminAccountResponse> result = service.list("ADMIN", " a%b_c! ", 0, 10);
        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo(id);
            assertThat(item.roleName()).isEqualTo("Super Admin");
        });

        when(users.searchByRoles(eq(Set.of(Role.ADMIN, Role.of("SUPPORT"))), eq("%"), eq(PageRequest.of(1, 5))))
                .thenReturn(new PageImpl<>(List.of()));
        assertThat(service.list("  ", " ", 1, 5).items()).isEmpty();
    }

    @Test
    void changeRoleRejectsSelfAndMissingTarget() {
        UUID callerId = UUID.randomUUID();
        RoleRow supportRow = new RoleRow("SUPPORT", "Support", false, true, false);
        when(roleCatalog.require("SUPPORT")).thenReturn(supportRow);

        assertThatThrownBy(() -> service.changeRole(callerId, callerId, "SUPPORT"))
                .isInstanceOf(ConflictException.class);
        verify(mutationSwitch).requireEnabled(RbacOperation.ACCOUNT_ROLE_CHANGE, callerId);

        UUID targetId = UUID.randomUUID();
        when(users.findRoleById(targetId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.changeRole(callerId, targetId, "SUPPORT"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void changeRoleThrowsNotFoundWhenLockedReadMisses() {
        UUID callerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        when(roleCatalog.require("SUPPORT")).thenReturn(new RoleRow("SUPPORT", "Support", false, true, false));
        when(users.findRoleById(targetId)).thenReturn(Optional.of(Role.ADMIN));
        when(users.findByIdForUpdate(targetId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.changeRole(callerId, targetId, "SUPPORT"))
                .isInstanceOf(NotFoundException.class);
        verify(users).lockActiveSuperAdmins();
    }

    @Test
    void changeRoleDemotesSuperAdminAndRevokesPats() {
        UUID callerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        AppUser target = new AppUser(targetId, targetId, "a@b.com", "h", "A", Role.ADMIN, UserStatus.ACTIVE);
        when(roleCatalog.require("SUPPORT")).thenReturn(new RoleRow("SUPPORT", "Support", false, true, false));
        when(users.findRoleById(targetId)).thenReturn(Optional.of(Role.ADMIN));
        when(users.findByIdForUpdate(targetId)).thenReturn(Optional.of(target));
        when(users.saveAndFlush(target)).thenReturn(target);
        when(roleCatalog.names()).thenReturn(Map.of());

        AdminAccountResponse response = service.changeRole(callerId, targetId, "SUPPORT");

        verify(registrationOwnerGuard).assertNotRegistrationOwner(target);
        verify(superAdminInvariant).assertNotLastActive(target);
        verify(accountCredentials).revokePersonalAccessTokensOnDemotion(targetId);
        assertThat(response.role()).isEqualTo("SUPPORT");
        assertThat(response.roleName()).isEqualTo("SUPPORT");
    }

    @Test
    void changeRolePromotesMemberWithoutDemotionGuardsAndHandlesForeignKeyFailure() {
        UUID callerId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        AppUser target = new AppUser(targetId, callerId, "m@b.com", "h", "M", Role.MEMBER, UserStatus.ACTIVE);
        when(roleCatalog.require("ADMIN")).thenReturn(new RoleRow("ADMIN", "Admin", true, false, true));
        when(users.findRoleById(targetId)).thenReturn(Optional.of(Role.MEMBER));
        when(users.findByIdForUpdate(targetId)).thenReturn(Optional.of(target));
        when(users.saveAndFlush(target)).thenReturn(target);
        when(roleCatalog.names()).thenReturn(Map.of("ADMIN", "Admin"));

        AdminAccountResponse response = service.changeRole(callerId, targetId, "ADMIN");
        assertThat(response.role()).isEqualTo("ADMIN");
        verify(accountCredentials, never()).revokePersonalAccessTokensOnDemotion(any());

        ConstraintViolationException fk = new ConstraintViolationException("fk", new SQLException(), "UPDATE",
                ConstraintViolations.APP_USER_ROLE_FK);
        doThrow(new DataIntegrityViolationException("fk", fk)).when(users).saveAndFlush(target);
        assertThatThrownBy(() -> service.changeRole(callerId, targetId, "ADMIN"))
                .isInstanceOf(LocalizedStatusException.class);

        DataIntegrityViolationException other = new DataIntegrityViolationException("other");
        doThrow(other).when(users).saveAndFlush(target);
        assertThatThrownBy(() -> service.changeRole(callerId, targetId, "ADMIN"))
                .isSameAs(other);
    }

    @Test
    void deactivateChecksSelfAdminRoleAndIdempotency() {
        UUID callerId = UUID.randomUUID();
        assertThatThrownBy(() -> service.deactivate(callerId, callerId))
                .isInstanceOf(ConflictException.class);

        UUID memberId = UUID.randomUUID();
        AppUser member = new AppUser(memberId, callerId, "m@b.com", "h", "M", Role.MEMBER, UserStatus.ACTIVE);
        when(users.findRoleById(memberId)).thenReturn(Optional.of(Role.MEMBER));
        when(users.findByIdForUpdate(memberId)).thenReturn(Optional.of(member));
        when(roleCatalog.find("MEMBER")).thenReturn(Optional.of(new RoleRow("MEMBER", "Member", true, false, false)));
        assertThatThrownBy(() -> service.deactivate(callerId, memberId))
                .isInstanceOf(ConflictException.class);

        UUID staffId = UUID.randomUUID();
        AppUser staff = new AppUser(staffId, callerId, "s@b.com", "h", "S", Role.of("SUPPORT"), UserStatus.ACTIVE);
        when(users.findRoleById(staffId)).thenReturn(Optional.of(Role.of("SUPPORT")));
        when(users.findByIdForUpdate(staffId)).thenReturn(Optional.of(staff));
        when(roleCatalog.find("SUPPORT")).thenReturn(Optional.of(new RoleRow("SUPPORT", "Support", false, true, false)));
        when(roleCatalog.names()).thenReturn(Map.of("SUPPORT", "Support"));

        AdminAccountResponse first = service.deactivate(callerId, staffId);
        assertThat(first.adminDisabled()).isTrue();
        verify(superAdminInvariant).assertNotLastActive(staff);
        verify(users).saveAndFlush(staff);

        Instant disabledAt = staff.getAdminDisabledAt();
        AdminAccountResponse second = service.deactivate(callerId, staffId);
        assertThat(second.adminDisabledAt()).isEqualTo(disabledAt);
        verify(users).saveAndFlush(staff);
    }

    @Test
    void activateClearsDisabledAndIsIdempotent() {
        UUID staffId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        AppUser staff = new AppUser(staffId, ownerId, "s@b.com", "h", "S", Role.of("SUPPORT"), UserStatus.ACTIVE);
        staff.deactivateAdmin(ownerId, Instant.now());
        when(users.findRoleById(staffId)).thenReturn(Optional.of(Role.of("SUPPORT")));
        when(users.findByIdForUpdate(staffId)).thenReturn(Optional.of(staff));
        when(roleCatalog.find("SUPPORT")).thenReturn(Optional.of(new RoleRow("SUPPORT", "Support", false, true, false)));
        when(roleCatalog.names()).thenReturn(Map.of("SUPPORT", "Support"));

        AdminAccountResponse activated = service.activate(staffId);
        assertThat(activated.adminDisabled()).isFalse();
        verify(users).saveAndFlush(staff);

        AdminAccountResponse alreadyActive = service.activate(staffId);
        assertThat(alreadyActive.adminDisabled()).isFalse();
        verify(users).saveAndFlush(staff);
    }
}
