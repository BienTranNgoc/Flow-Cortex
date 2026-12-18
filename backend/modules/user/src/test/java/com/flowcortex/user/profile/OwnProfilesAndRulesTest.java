package com.flowcortex.user.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.OwnProfile;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import com.flowcortex.user.emailconfirm.RegistrationConflictException;
import com.flowcortex.user.infrastructure.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;

class OwnProfilesAndRulesTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    @Test
    void ownProfilesGetUpdateNamesAndChangeUsername() {
        AppUserRepository users = mock(AppUserRepository.class);
        UsernameRules rules = mock(UsernameRules.class);
        OwnProfilesImpl service = new OwnProfilesImpl(users, rules, Clock.fixed(NOW, ZoneOffset.UTC));

        UUID missingId = UUID.randomUUID();
        when(users.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(missingId)).isInstanceOf(NotFoundException.class);

        UUID suspendedId = UUID.randomUUID();
        AppUser suspended = new AppUser(suspendedId, suspendedId, "s@e.com", "h", "S", Role.MEMBER,
                UserStatus.SUSPENDED);
        when(users.findById(suspendedId)).thenReturn(Optional.of(suspended));
        assertThatThrownBy(() -> service.get(suspendedId)).isInstanceOf(AccessDeniedException.class);

        UUID activeId = UUID.randomUUID();
        AppUser active = new AppUser(activeId, activeId, "a@e.com", "h", "Old Name", Role.MEMBER, UserStatus.ACTIVE);
        active.changeUsername("alice", NOW.minusSeconds(10));
        when(users.findById(activeId)).thenReturn(Optional.of(active));
        when(users.findByIdForUpdate(activeId)).thenReturn(Optional.of(active));

        OwnProfile profile = service.get(activeId);
        assertThat(profile.username()).isEqualTo("alice");
        assertThat(profile.usernameNextChangeAt()).isAfter(NOW);

        OwnProfile updated = service.updateNames(activeId, "  New Name  ", "  ", null);
        assertThat(updated.name()).isEqualTo("New Name");
        assertThat(updated.firstName()).isNull();
        assertThat(updated.lastName()).isNull();

        OwnProfile withNames = service.updateNames(activeId, "First Last", " First ", " Last ");
        assertThat(withNames.firstName()).isEqualTo("First");
        assertThat(withNames.lastName()).isEqualTo("Last");

        OwnProfile changed = service.changeUsername(activeId, "bob_1");
        assertThat(changed.username()).isEqualTo("alice");
        verify(rules).change(active, "bob_1", NOW);
    }

    @Test
    void ownProfilesShowsNullNextChangeAtAfterCooldown() {
        AppUserRepository users = mock(AppUserRepository.class);
        OwnProfilesImpl service = new OwnProfilesImpl(users, mock(UsernameRules.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        UUID id = UUID.randomUUID();
        AppUser user = new AppUser(id, id, "a@e.com", "h", "A", Role.MEMBER, UserStatus.ACTIVE);
        user.changeUsername("alice", NOW.minus(UsernamePolicy.COOLDOWN).minusSeconds(1));
        when(users.findById(id)).thenReturn(Optional.of(user));

        assertThat(service.get(id).usernameNextChangeAt()).isNull();
    }

    @Test
    void usernameRulesChangeCoversNoopRefusalHoldAndConflicts() {
        AppUserRepository users = mock(AppUserRepository.class);
        UsernameHoldRepository holds = mock(UsernameHoldRepository.class);
        UsernameRules rules = new UsernameRules(users, holds);

        UUID id = UUID.randomUUID();
        AppUser user = new AppUser(id, id, "a@e.com", "h", "A", Role.MEMBER, UserStatus.ACTIVE);
        user.changeUsername("alice", null);

        rules.change(user, "alice", NOW);
        verify(users, never()).saveAndFlush(any());

        rules.change(user, "alice_2", NOW);
        assertThat(user.getUsername()).isEqualTo("alice_2");
        verify(holds).upsert("alice", id, NOW.plus(UsernamePolicy.COOLDOWN), NOW);
        verify(holds).deleteByUsername("alice_2");

        assertThatThrownBy(() -> rules.change(user, "alice_3", NOW.plusSeconds(10)))
                .isInstanceOf(UsernameChangeTooSoonException.class)
                .satisfies(ex -> assertThat(((UsernameChangeTooSoonException) ex).getNextChangeAt()).isAfter(NOW));

        AppUser fresh = new AppUser(id, id, "a@e.com", "h", "A", Role.MEMBER, UserStatus.ACTIVE);
        assertThatThrownBy(() -> rules.change(fresh, "admin", NOW))
                .isInstanceOf(UnprocessableEntityException.class);

        when(users.existsByUsernameAndIdNot("taken", id)).thenReturn(true);
        assertThatThrownBy(() -> rules.change(fresh, "taken", NOW))
                .isInstanceOf(RegistrationConflictException.class);

        when(users.existsByUsernameAndIdNot("held", id)).thenReturn(false);
        when(holds.findActiveForOther("held", id, NOW)).thenReturn(Optional.of(new UsernameHold()));
        assertThatThrownBy(() -> rules.change(fresh, "held", NOW))
                .isInstanceOf(RegistrationConflictException.class);
    }

    @Test
    void usernameRulesHandlesDataIntegrityAndNewAccountChecks() {
        AppUserRepository users = mock(AppUserRepository.class);
        UsernameHoldRepository holds = mock(UsernameHoldRepository.class);
        UsernameRules rules = new UsernameRules(users, holds);

        UUID id = UUID.randomUUID();
        AppUser user = new AppUser(id, id, "a@e.com", "h", "A", Role.MEMBER, UserStatus.ACTIVE);

        doThrow(new DataIntegrityViolationException("dup", new RuntimeException("uq_app_user_username_ci")))
                .when(users).saveAndFlush(user);
        assertThatThrownBy(() -> rules.change(user, "race_user", NOW))
                .isInstanceOf(RegistrationConflictException.class);

        doThrow(new DataIntegrityViolationException("other", new RuntimeException("other_constraint")))
                .when(users).saveAndFlush(user);
        assertThatThrownBy(() -> rules.change(user, "other_user", NOW))
                .isInstanceOf(DataIntegrityViolationException.class);

        rules.assertAllowedForNewAccount("good_name", NOW);
        assertThatThrownBy(() -> rules.assertAllowedForNewAccount("admin", NOW))
                .isInstanceOf(UnprocessableEntityException.class);

        when(holds.findActive("held_new", NOW)).thenReturn(Optional.of(new UsernameHold()));
        assertThatThrownBy(() -> rules.assertAllowedForNewAccount("held_new", NOW))
                .isInstanceOf(RegistrationConflictException.class);
    }

    @Test
    void usernameHoldAndTermsValidation() {
        UsernameHold hold = new UsernameHold();
        assertThat(hold.getUsername()).isNull();
        assertThat(hold.getUserId()).isNull();
        assertThat(hold.getExpiresAt()).isNull();

        assertThatThrownBy(() -> UsernameTerms.parseBlocklist(List.of("bad_row")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> UsernameTerms.parseBlocklist(List.of("unknown\texact\tfoo")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> UsernameTerms.parseBlocklist(List.of("reserved\tbadmode\tfoo")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> UsernameTerms.parseBlocklist(List.of("reserved\texact\t   ")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> UsernameTerms.parseBlocklist(List.of("# comment", "")))
                .isInstanceOf(IllegalStateException.class);
    }
}
