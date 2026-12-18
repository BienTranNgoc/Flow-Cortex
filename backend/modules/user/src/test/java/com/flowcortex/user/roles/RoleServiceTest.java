package com.flowcortex.user.roles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.infrastructure.RoleDetailRow;
import com.flowcortex.user.infrastructure.RoleRepository;
import com.flowcortex.user.roles.RbacMutationSwitch.RbacOperation;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

class RoleServiceTest {

    private final RoleRepository roles = mock(RoleRepository.class);
    private final RbacMutationSwitch mutationSwitch = mock(RbacMutationSwitch.class);
    private final RoleService service = new RoleService(roles, mutationSwitch);
    private final UUID actor = UUID.randomUUID();

    @Test
    void createStripsTextAndStoresDistinctKeys() {
        when(roles.exists("CONTENT_MOD")).thenReturn(false);
        when(roles.insertCustomIfAbsent("CONTENT_MOD", "Content Mod", "Handles reports"))
                .thenReturn(Optional.of("CONTENT_MOD"));

        String code = service.create(actor, " Content Mod ", " Handles reports ",
                List.of("user.account.view", "user.account.view"));

        assertThat(code).isEqualTo("CONTENT_MOD");
        verify(mutationSwitch).requireEnabled(RbacOperation.ROLE_CREATE, actor);
        verify(roles).replaceKeys("CONTENT_MOD", List.of("user.account.view"));
    }

    @Test
    void createHandlesNullKeysAndBlankDescription() {
        when(roles.exists("REVIEWER")).thenReturn(false);
        when(roles.insertCustomIfAbsent("REVIEWER", "Reviewer", null))
                .thenReturn(Optional.of("REVIEWER"));

        String code = service.create(actor, "Reviewer", "   ", null);

        assertThat(code).isEqualTo("REVIEWER");
        verify(roles).replaceKeys("REVIEWER", List.of());
    }

    @Test
    void createHandlesNullDescription() {
        when(roles.exists("REVIEWER")).thenReturn(false);
        when(roles.insertCustomIfAbsent("REVIEWER", "Reviewer", null))
                .thenReturn(Optional.of("REVIEWER"));

        assertThat(service.create(actor, "Reviewer", null, List.of())).isEqualTo("REVIEWER");
    }

    @Test
    void createSkipsReservedAndExistingCodesAndRetriesRace() {
        when(roles.exists("NEW_2")).thenReturn(true);
        when(roles.exists("NEW_3")).thenReturn(false);
        when(roles.exists("NEW_4")).thenReturn(false);
        when(roles.insertCustomIfAbsent("NEW_3", "New", null)).thenReturn(Optional.empty());
        when(roles.insertCustomIfAbsent("NEW_4", "New", null)).thenReturn(Optional.of("NEW_4"));

        String code = service.create(actor, "New", null, List.of());

        assertThat(code).isEqualTo("NEW_4");
    }

    @Test
    void createThrowsConflictAfterMaxInsertAttempts() {
        when(roles.exists(anyString())).thenReturn(false);
        when(roles.insertCustomIfAbsent(anyString(), eq("Analyst"), eq(null)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(actor, "Analyst", null, List.of()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void createThrowsConflictWhenAllSuffixesTaken() {
        when(roles.exists(anyString())).thenReturn(true);

        assertThatThrownBy(() -> service.create(actor, "Analyst", null, List.of()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void createMapsDuplicateKeyToNameTakenConflict() {
        when(roles.exists("ANALYST")).thenReturn(false);
        when(roles.insertCustomIfAbsent("ANALYST", "Analyst", null))
                .thenThrow(new DuplicateKeyException("uq_role_name_ci"));

        assertThatThrownBy(() -> service.create(actor, "Analyst", null, List.of()))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void createRejectsInvalidPermissions() {
        assertThatThrownBy(() -> service.create(actor, "Analyst", null, List.of("bad.key")))
                .isInstanceOf(UnprocessableEntityException.class);
    }

    @Test
    void updateChangesProvidedFields() {
        RoleDetailRow existing = new RoleDetailRow("ANALYST", "Analyst", "Old", false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(existing));

        service.update(actor, "ANALYST", " Senior Analyst ", " New desc ");

        verify(mutationSwitch).requireEnabled(RbacOperation.ROLE_UPDATE, actor);
        verify(roles).updateText("ANALYST", "Senior Analyst", "New desc");
    }

    @Test
    void updatePreservesFieldsWhenNull() {
        RoleDetailRow existing = new RoleDetailRow("ANALYST", "Analyst", "Old", false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(existing));

        service.update(actor, "ANALYST", null, null);

        verify(roles).updateText("ANALYST", "Analyst", "Old");
    }

    @Test
    void updateThrowsNotFoundAndRejectsSystemRole() {
        when(roles.findDetail("MISSING")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(actor, "MISSING", "X", null))
                .isInstanceOf(NotFoundException.class);

        RoleDetailRow system = new RoleDetailRow("ADMIN", "Admin", null, true, true, false, 1);
        when(roles.findDetail("ADMIN")).thenReturn(Optional.of(system));
        assertThatThrownBy(() -> service.update(actor, "ADMIN", "X", null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void updateMapsDuplicateKeyToNameTakenConflict() {
        RoleDetailRow existing = new RoleDetailRow("ANALYST", "Analyst", null, false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(existing));
        doThrow(new DuplicateKeyException("uq_role_name_ci"))
                .when(roles).updateText("ANALYST", "Other", null);

        assertThatThrownBy(() -> service.update(actor, "ANALYST", "Other", "  "))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deleteRemovesUnusedCustomRole() {
        RoleDetailRow existing = new RoleDetailRow("ANALYST", "Analyst", null, false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(existing));
        when(roles.holderCount("ANALYST")).thenReturn(0);

        service.delete(actor, "ANALYST");

        verify(mutationSwitch).requireEnabled(RbacOperation.ROLE_DELETE, actor);
        verify(roles).delete("ANALYST");
    }

    @Test
    void deleteRejectsSystemRoleAndAssignedRole() {
        RoleDetailRow system = new RoleDetailRow("ADMIN", "Admin", null, true, true, false, 1);
        when(roles.findDetail("ADMIN")).thenReturn(Optional.of(system));
        assertThatThrownBy(() -> service.delete(actor, "ADMIN"))
                .isInstanceOf(ConflictException.class);

        RoleDetailRow custom = new RoleDetailRow("ANALYST", "Analyst", null, false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(custom));
        when(roles.holderCount("ANALYST")).thenReturn(2);
        assertThatThrownBy(() -> service.delete(actor, "ANALYST"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deleteTranslatesForeignKeyRaceToConflict() {
        RoleDetailRow custom = new RoleDetailRow("ANALYST", "Analyst", null, false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(custom));
        when(roles.holderCount("ANALYST")).thenReturn(0, 1);
        doThrow(new DataIntegrityViolationException("fk", new SQLException("fk", "23503")))
                .when(roles).delete("ANALYST");

        assertThatThrownBy(() -> service.delete(actor, "ANALYST"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deleteRethrowsNonForeignKeyDataIntegrityViolation() {
        RoleDetailRow custom = new RoleDetailRow("ANALYST", "Analyst", null, false, true, false, 1);
        when(roles.findDetail("ANALYST")).thenReturn(Optional.of(custom));
        when(roles.holderCount("ANALYST")).thenReturn(0);
        DataIntegrityViolationException other = new DataIntegrityViolationException("other", new SQLException("err", "23505"));
        doThrow(other).when(roles).delete("ANALYST");

        assertThatThrownBy(() -> service.delete(actor, "ANALYST"))
                .isSameAs(other);
    }
}
