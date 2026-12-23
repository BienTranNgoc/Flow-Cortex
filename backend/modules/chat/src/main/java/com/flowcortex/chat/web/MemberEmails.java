package com.flowcortex.chat.web;

import com.flowcortex.shared.security.authz.Permission;
import com.flowcortex.user.api.AdminPermissions;
import com.flowcortex.user.api.UserDirectory;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/** Member emails as an admin page of the chat may show them: masked for a reader without {@code user.account.view_pii}. */
@Component
class MemberEmails {

    private final UserDirectory users;
    private final AdminPermissions permissions;

    MemberEmails(UserDirectory users, AdminPermissions permissions) {
        this.users = users;
        this.permissions = permissions;
    }

    boolean unmaskedFor(UUID readerId) {
        try {
            permissions.require(readerId, Permission.USER_ACCOUNT_VIEW_PII);
            return true;
        } catch (AccessDeniedException missingKey) {
            return false;
        }
    }

    /** By member id; a member whose account is gone has no entry. */
    Map<UUID, String> shownTo(UUID readerId, List<UUID> memberIds) {
        return find(memberIds, unmaskedFor(readerId));
    }

    /** For a caller that already asked {@link #unmaskedFor}, to act on the answer first. */
    Map<UUID, String> find(List<UUID> memberIds, boolean unmasked) {
        return unmasked ? users.findEmailsByIds(memberIds) : users.findMaskedEmailsByIds(memberIds);
    }
}
