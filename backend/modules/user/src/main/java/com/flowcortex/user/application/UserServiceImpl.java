package com.flowcortex.user.application;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.UnknownRoleException;
import com.flowcortex.user.api.UserActivatedEvent;
import com.flowcortex.user.api.UserQuery;
import com.flowcortex.user.api.UserService;
import com.flowcortex.user.api.UserStats;
import com.flowcortex.user.api.UserView;
import com.flowcortex.user.application.UserMutationPolicy.UserMutation;
import com.flowcortex.user.domain.AppUser;
import com.flowcortex.user.domain.Role;
import com.flowcortex.user.domain.UserStatus;
import com.flowcortex.user.emailconfirm.EmailConfirmationService;
import com.flowcortex.user.infrastructure.AppUserRepository;
import com.flowcortex.user.infrastructure.RoleRow;
import com.flowcortex.user.infrastructure.UserDirectoryRepository;
import com.flowcortex.user.pii.PiiMask;
import com.flowcortex.user.roles.RbacMutationRules;
import com.flowcortex.user.roles.RbacMutationSwitch;
import com.flowcortex.user.roles.RbacMutationSwitch.RbacOperation;
import com.flowcortex.user.totp.TotpProblems;
import com.flowcortex.user.totp.TotpService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Implementation of {@link UserService}.
 *
 * <p>Duplicate-email safety is not check-then-insert (races); every write flushes immediately
 * ({@code saveAndFlush}) so a {@code UNIQUE (email)} violation surfaces synchronously here as a
 * {@link DataIntegrityViolationException}, translated to {@link ConflictException} (409).
 */
@Service
class UserServiceImpl implements UserService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccountCredentials accountCredentials;
    private final ApplicationEventPublisher events;
    private final EmailConfirmationService emailLinks;
    private final AdminPermissions adminPermissions;
    private final SuperAdminInvariant superAdminInvariant;
    private final RegistrationOwnerGuard registrationOwnerGuard;
    private final RoleCatalog roleCatalog;
    private final RbacMutationSwitch mutationSwitch;
    private final UserDirectoryRepository directory;
    private final TotpService totp;
    private final AuditEventWriter audit;
    private final Clock clock;

    UserServiceImpl(AppUserRepository userRepository, PasswordEncoder passwordEncoder,
            AccountCredentials accountCredentials, ApplicationEventPublisher events,
            EmailConfirmationService emailLinks, AdminPermissions adminPermissions,
            SuperAdminInvariant superAdminInvariant, RegistrationOwnerGuard registrationOwnerGuard,
            RoleCatalog roleCatalog, RbacMutationSwitch mutationSwitch, UserDirectoryRepository directory,
            TotpService totp, AuditEventWriter audit,
            Clock clock) {
        this.roleCatalog = roleCatalog;
        this.mutationSwitch = mutationSwitch;
        this.directory = directory;
        this.totp = totp;
        this.audit = audit;
        this.clock = clock;
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.accountCredentials = accountCredentials;
        this.events = events;
        this.emailLinks = emailLinks;
        this.adminPermissions = adminPermissions;
        this.superAdminInvariant = superAdminInvariant;
        this.registrationOwnerGuard = registrationOwnerGuard;
    }

    @Override
    @Transactional
    public UserView createInitialAdmin(String email, String rawPassword, String name) {
        UUID id = UUID.randomUUID();
        return createRow(id, id, email, rawPassword, name, Role.ADMIN);
    }

    @Override
    @Transactional
    public UserView createUser(UUID callerId, String email, String rawPassword, String name, String role) {
        AppUser caller = requireActiveCaller(callerId);
        RoleRow newRole = roleCatalog.require(role);
        requireKeys(caller, UserMutationPolicy.requiredKeys(UserMutation.create(newRole)));
        if (RbacMutationRules.gatesCreate(newRole)) {
            mutationSwitch.requireEnabled(RbacOperation.STAFF_ACCOUNT_CREATE, callerId);
        }
        return createRow(UUID.randomUUID(), scopeOf(caller), email, rawPassword, name, Role.of(newRole.code()));
    }

    private UserView createRow(UUID id, UUID ownerId, String email, String rawPassword, String name, Role role) {
        AppUser user = new AppUser(id, ownerId, email, passwordEncoder.encode(rawPassword), name, role,
                UserStatus.ACTIVE);
        UserView created = save(user, email, role.code());
        // An admin-created account is confirmed on creation, so it is usable at once.
        events.publishEvent(new UserActivatedEvent(id));
        return created;
    }

    @Override
    @Transactional(readOnly = true)
    public UserView getUser(UUID callerId, UUID id) {
        AppUser caller = requireActiveCaller(callerId);
        return toView(requireOwned(scopeOf(caller), id));
    }

    @Override
    @Transactional(readOnly = true)
    public PageView<UserView> searchUsers(UUID callerId, UserQuery query, int page, int size) {
        AppUser caller = requireActiveCaller(callerId);
        query.role().filter(code -> !directory.roleExists(code)).ifPresent(code -> {
            throw new UnknownRoleException(code);
        });
        UUID scope = scopeOf(caller);
        Instant now = clock.instant();
        long total = directory.count(scope, query, now);
        List<UserView> items = total == 0 ? List.of()
                : directory.page(scope, query, now, (long) page * size, size);
        return new PageView<>(items, page, size, total);
    }

    @Override
    @Transactional(readOnly = true)
    public UserStats userStats(UUID callerId) {
        AppUser caller = requireActiveCaller(callerId);
        return directory.stats(scopeOf(caller), clock.instant());
    }

    @Override
    @Transactional
    public UserView updateUser(UUID callerId, UUID id, String email, String name, String role, String status) {
        AppUser caller = requireActiveCaller(callerId);
        AppUser user = requireOwned(scopeOf(caller), id);
        RoleRow newRoleRow = role == null || role.isBlank() ? null : roleCatalog.require(role);
        Role newRole = newRoleRow == null ? null : Role.of(newRoleRow.code());
        UserStatus newStatus = status == null || status.isBlank() ? null : parseStatus(status);
        if (id.equals(callerId)) {
            // The caller's own row is in its scope, so requireOwned can't catch an admin
            // locking itself out by suspending or downgrading its own account.
            requireNotSelfLockout(user, newRole, newStatus);
        }
        requireKeys(caller, UserMutationPolicy.requiredKeys(UserMutation.update(
                roleCatalog.require(user.getRole().code()), newRoleRow, user.getStatus(), newStatus)));
        requireRealValues(user, email, name);
        if (RbacMutationRules.gatesUpdate(user.getRole().code(), newRoleRow)) {
            mutationSwitch.requireEnabled(RbacOperation.USER_ROLE_CHANGE, callerId);
        }
        boolean leavesAdminRole = user.getRole().isSuperAdmin() && newRole != null && !newRole.isSuperAdmin();
        boolean suspends = newStatus == UserStatus.SUSPENDED;
        if (leavesAdminRole || suspends) {
            registrationOwnerGuard.assertNotRegistrationOwner(user);
            superAdminInvariant.assertNotLastActive(user);
        }
        if (email != null && !email.isBlank()) {
            if (!email.equalsIgnoreCase(user.getEmail())) {
                // A link mailed to the old address must not reset or confirm the account any more.
                emailLinks.retireOpenLinks(user.getId());
            }
            user.changeEmail(email);
        }
        if (name != null && !name.isBlank()) {
            user.changeName(name);
        }
        if (newRole != null) {
            user.changeRole(newRole, newRoleRow.isAdminAccount());
        }
        if (leavesAdminRole && !suspends) {
            // Suspension revokes every credential below; a plain demotion must still drop the tokens,
            // or promoting the account again would revive ones its owner could not see or revoke.
            accountCredentials.revokePersonalAccessTokensOnDemotion(id);
        }
        if (newStatus != null) {
            boolean reactivated = user.getStatus() != UserStatus.ACTIVE && newStatus == UserStatus.ACTIVE;
            user.changeStatus(newStatus);
            if (newStatus == UserStatus.SUSPENDED) {
                // Refresh tokens would otherwise keep minting access tokens for a suspended account,
                // and its emailed links would work again once it is reactivated.
                accountCredentials.revokeAllFor(id);
                emailLinks.retireOpenLinks(id);
            }
            // An account confirmed while suspended was never activated; listeners tolerate a repeat.
            if (reactivated && user.isEmailConfirmed()) {
                events.publishEvent(new UserActivatedEvent(id));
            }
        }
        return save(user, email, role);
    }

    @Override
    @Transactional
    public void deleteUser(UUID callerId, UUID id) {
        AppUser caller = requireActiveCaller(callerId);
        // Deleting the caller's own row would orphan every account whose owner_id points at it,
        // making them unreachable through the API.
        if (id.equals(callerId)) {
            throw new ConflictException(new LocalizedMessage("user.cannotDeleteSelf"));
        }
        AppUser user = requireOwned(scopeOf(caller), id);
        requireKeys(caller, UserMutationPolicy.requiredKeys(
                UserMutation.delete(roleCatalog.require(user.getRole().code()))));
        registrationOwnerGuard.assertNotRegistrationOwner(user);
        superAdminInvariant.assertNotLastActive(user);
        userRepository.delete(user);
    }

    @Override
    @Transactional
    public void resetTotp(UUID callerId, UUID id) {
        AppUser caller = requireActiveCaller(callerId);
        // Checked before the scope: a staff caller's own row is outside its scope and would answer 404.
        if (id.equals(callerId)) {
            throw new UnprocessableEntityException(new LocalizedMessage("auth.totp.resetSelf"), "TOTP_RESET_SELF");
        }
        AppUser target = requireOwned(scopeOf(caller), id);
        requireKeys(caller, UserMutationPolicy.requiredKeys(
                UserMutation.totpReset(roleCatalog.require(target.getRole().code()))));
        // A pending, unconfirmed setup is TOTP off: deleteFor would remove it and report a secret.
        if (!totp.isEnabled(id) || !totp.deleteFor(id)) {
            throw new TotpProblems.NotEnabled();
        }
        accountCredentials.revokeAllFor(id);
        // The audit row commits on its own, so it is written only once the reset is certain to stay.
        afterCommit(() -> audit.write(AuthEventType.TOTP_RESET, id, null, null,
                AuthEventType.metadata("userId", id.toString(), "actorId", callerId.toString())));
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /**
     * The routes authorize by key, but a suspended caller with a still-valid token must not keep
     * working for the token's remaining TTL, so the caller's row is loaded and gated here too.
     */
    private AppUser requireActiveCaller(UUID callerId) {
        AppUser caller = userRepository.findById(callerId)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("user.notFound", callerId)));
        AccountStatusGuard.requireActive(caller);
        return caller;
    }

    /** A super admin acts in the scope of its own id; staff act in the scope of the admin that owns them. */
    static UUID scopeOf(AppUser caller) {
        return caller.getRole().isSuperAdmin() ? caller.getId() : caller.getOwnerId();
    }

    /**
     * The route posture checked the base key; this checks the keys the body adds. An active super
     * admin holds every key, so it costs no read; any other caller is checked against the keys of its role.
     */
    private void requireKeys(AppUser caller, Set<Permission> keys) {
        if (caller.getRole().isSuperAdmin() && !caller.isAdminDisabled()) {
            return;
        }
        for (Permission key : keys) {
            adminPermissions.require(caller.getId(), key);
        }
    }

    /** Admin responses carry masked email and name; one sent back as an edit must not overwrite the real value. */
    private static void requireRealValues(AppUser user, String email, String name) {
        if (PiiMask.isMaskOf(email, user.getEmail(), PiiMask.Kind.EMAIL)
                || PiiMask.isMaskOf(name, user.getName(), PiiMask.Kind.NAME)) {
            throw new UnprocessableEntityException(new LocalizedMessage("user.maskedValue"), "user.maskedValue");
        }
    }

    /**
     * Rejects a self-edit that would suspend the caller or change its role; a no-op self-update
     * (same status/role, or {@code null}) still succeeds.
     */
    private static void requireNotSelfLockout(AppUser self, Role newRole, UserStatus newStatus) {
        boolean suspendsSelf = newStatus == UserStatus.SUSPENDED;
        boolean changesOwnRole = newRole != null && newRole != self.getRole();
        if (suspendsSelf || changesOwnRole) {
            throw new ConflictException(new LocalizedMessage("user.cannotDemoteSelf"));
        }
    }

    /**
     * A role deleted after the catalog lookup fails {@code fk_app_user_role} at the flush: that is an
     * unknown role, not a taken email. Every other constraint keeps the email answer.
     */
    private UserView save(AppUser user, String email, String requestedRole) {
        try {
            return toView(userRepository.saveAndFlush(user));
        } catch (DataIntegrityViolationException e) {
            if (ConstraintViolations.isRoleForeignKey(e)) {
                throw RoleCatalog.unknown(requestedRole);
            }
            throw new ConflictException(new LocalizedMessage("user.emailTaken", email));
        }
    }

    private UserView toView(AppUser user) {
        return AppUserMapper.toUserView(user, roleCatalog.names(), clock.instant(),
                directory.staffTarget(user.getRole().code()), totp.isEnabled(user.getId()));
    }

    private AppUser requireOwned(UUID ownerId, UUID id) {
        return userRepository.findByOwnerIdAndId(ownerId, id)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("user.notFound", id)));
    }

    private static UserStatus parseStatus(String value) {
        try {
            return UserStatus.valueOf(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("Invalid status: " + value);
        }
    }
}
