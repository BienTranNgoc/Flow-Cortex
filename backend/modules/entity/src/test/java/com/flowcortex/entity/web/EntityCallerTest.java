package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.web.EntityCaller.Caller;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.space.api.SessionSpaces;
import com.flowcortex.space.api.SpaceAccess;
import com.flowcortex.space.api.SpaceAction;
import com.flowcortex.space.api.SpaceContext;
import com.flowcortex.space.api.SpaceRole;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class EntityCallerTest {

    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final SessionSpaces sessionSpaces = mock(SessionSpaces.class);
    private final SpaceAccess spaceAccess = mock(SpaceAccess.class);
    private final EntityCaller entityCaller = new EntityCaller(userDirectory, sessionSpaces, spaceAccess);

    private static Jwt jwt(UUID userId) {
        return new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("sub", userId.toString()));
    }

    @Test
    void resolvesCallerWhenUserAndAccessExist() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        CurrentUser user = new CurrentUser(userId, userId, "u@example.com", "User", "MEMBER", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(sessionSpaces.sessionSpace(userId)).thenReturn(new SpaceContext(spaceId, SpaceRole.MANAGER));

        Caller caller = entityCaller.require(jwt(userId), SpaceAction.ENTITY_READ);

        assertThat(caller).isEqualTo(new Caller(userId, spaceId));
    }

    @Test
    void throwsNotFoundWhenUserMissingOrAccessDenied() {
        UUID userId = UUID.randomUUID();
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> entityCaller.require(jwt(userId), SpaceAction.ENTITY_READ))
                .isInstanceOf(NotFoundException.class);

        UUID spaceId = UUID.randomUUID();
        CurrentUser user = new CurrentUser(userId, userId, "u@example.com", "User", "MEMBER", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(sessionSpaces.sessionSpace(userId)).thenReturn(new SpaceContext(spaceId, SpaceRole.MANAGER));
        doAnswer(inv -> {
            Supplier<? extends RuntimeException> supplier = inv.getArgument(3);
            throw supplier.get();
        }).when(spaceAccess).assertCan(eq(userId), eq(SpaceAction.ENTITY_WRITE), eq(spaceId), any());

        assertThatThrownBy(() -> entityCaller.require(jwt(userId), SpaceAction.ENTITY_WRITE))
                .isInstanceOf(NotFoundException.class);
    }
}
