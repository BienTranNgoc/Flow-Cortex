package com.flowcortex.user.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingActors;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InfrastructureAdaptersAndRecordsTest {

    @Test
    void roleRowIsAdminAccountWhenStaffOrSuperAdmin() {
        assertThat(new RoleRow("ADMIN", "Admin", true, false, true).isAdminAccount()).isTrue();
        assertThat(new RoleRow("SUPPORT", "Support", false, true, false).isAdminAccount()).isTrue();
        assertThat(new RoleRow("BOTH", "Both", false, true, true).isAdminAccount()).isTrue();
        assertThat(new RoleRow("MEMBER", "Member", true, false, false).isAdminAccount()).isFalse();
    }

    @Test
    void recordsExposeComponents() {
        RoleDetailRow detail = new RoleDetailRow("SUPPORT", "Support", "desc", false, true, false, 3);
        assertThat(detail.code()).isEqualTo("SUPPORT");
        assertThat(detail.permissionsVersion()).isEqualTo(3);

        UUID id = UUID.randomUUID();
        assertThat(new UserEmail(id, "a@example.com").email()).isEqualTo("a@example.com");
        assertThat(new UserName(id, "Alice").name()).isEqualTo("Alice");
    }

    @Test
    void settingActorsAdapterDelegatesToUserDirectory() {
        UserDirectory directory = mock(UserDirectory.class);
        SettingActors adapter = new SettingActorsAdapter(directory);
        UUID id = UUID.randomUUID();
        Map<UUID, String> expected = Map.of(id, "a@example.com");
        when(directory.findEmailsByIds(List.of(id))).thenReturn(expected);

        assertThat(adapter.emailsOf(List.of(id))).isEqualTo(expected);
        verify(directory).findEmailsByIds(List.of(id));
    }

    @Test
    void userMailRecipientsReturnsEmailWhenFoundAndEmptyWhenMissing() {
        AppUserRepository repo = mock(AppUserRepository.class);
        UserMailRecipients recipients = new UserMailRecipients(repo);
        UUID presentId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        AppUser user = new AppUser(presentId, presentId, "alice@example.com", "hash", "Alice", Role.MEMBER,
                UserStatus.ACTIVE);
        when(repo.findById(presentId)).thenReturn(Optional.of(user));
        when(repo.findById(missingId)).thenReturn(Optional.empty());

        assertThat(recipients.emailOf(presentId)).contains("alice@example.com");
        assertThat(recipients.emailOf(missingId)).isEmpty();
    }

    @Test
    void appUserRepositoryDefaultMethodsDelegate() {
        AppUserRepository repo = mock(AppUserRepository.class, CALLS_REAL_METHODS);
        UUID id = UUID.randomUUID();
        when(repo.findRoleCodeById(id)).thenReturn(Optional.of("ADMIN"));
        assertThat(repo.findRoleById(id)).contains(Role.ADMIN);

        UUID missingId = UUID.randomUUID();
        when(repo.findRoleCodeById(missingId)).thenReturn(Optional.empty());
        assertThat(repo.findRoleById(missingId)).isEmpty();

        List<AppUser> admins = List.of(new AppUser(id, id, "a@b.com", "h", "A", Role.ADMIN, UserStatus.ACTIVE));
        when(repo.lockActiveWithRole(Role.ADMIN)).thenReturn(admins);
        assertThat(repo.lockActiveSuperAdmins()).isSameAs(admins);
    }
}
