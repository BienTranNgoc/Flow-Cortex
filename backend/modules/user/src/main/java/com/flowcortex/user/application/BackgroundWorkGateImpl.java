package com.flowcortex.user.application;

import com.flowcortex.user.api.BackgroundWorkGate;
import com.flowcortex.user.infrastructure.AppUserRepository;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One read of {@code app_user}: active accounts with no deletion request. */
@Service
class BackgroundWorkGateImpl implements BackgroundWorkGate {

    private final AppUserRepository users;

    BackgroundWorkGateImpl(AppUserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> allowed(Collection<UUID> ownerIds) {
        if (ownerIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(users.findActiveWithoutDeletionRequest(ownerIds));
    }
}
