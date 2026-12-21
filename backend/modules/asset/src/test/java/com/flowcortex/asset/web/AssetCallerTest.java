package com.flowcortex.asset.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.web.AssetCaller.Caller;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.space.api.SessionSpaces;
import com.flowcortex.space.api.SpaceAccess;
import com.flowcortex.space.api.SpaceAction;
import com.flowcortex.space.api.SpaceContext;
import com.flowcortex.space.api.SpaceRole;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AssetCallerTest {

    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final SessionSpaces sessionSpaces = mock(SessionSpaces.class);
    private final SpaceAccess spaceAccess = mock(SpaceAccess.class);
    private final AssetCaller assetCaller = new AssetCaller(userDirectory, sessionSpaces, spaceAccess);

    private static Jwt jwt(UUID subject) {
        return Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(subject.toString())
                .build();
    }

    @Test
    void requireDefaultsToSpaceReadAndReturnsResolvedCaller() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        CurrentUser user = new CurrentUser(userId, userId, "u@example.com", "User", "ADMIN", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(sessionSpaces.sessionSpace(userId)).thenReturn(new SpaceContext(spaceId, SpaceRole.MANAGER));

        Caller caller = assetCaller.require(jwt(userId));

        assertThat(caller).isEqualTo(new Caller(userId, spaceId));
        verify(spaceAccess).assertCan(eq(userId), eq(SpaceAction.SPACE_READ), eq(spaceId), any());
    }

    @Test
    void requireThrowsNotFoundWhenUserMissing() {
        UUID userId = UUID.randomUUID();
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> assetCaller.require(jwt(userId)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void requirePropagatesAssetNotFoundFromSpaceAccessSupplier() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        CurrentUser user = new CurrentUser(userId, userId, "u@example.com", "User", "ADMIN", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(sessionSpaces.sessionSpace(userId)).thenReturn(new SpaceContext(spaceId, SpaceRole.VIEWER));
        doAnswer(invocation -> {
            Supplier<? extends RuntimeException> supplier = invocation.getArgument(3);
            throw supplier.get();
        }).when(spaceAccess).assertCan(eq(userId), eq(SpaceAction.ASSET_WRITE), eq(spaceId), any());

        assertThatThrownBy(() -> assetCaller.require(jwt(userId), SpaceAction.ASSET_WRITE))
                .isInstanceOf(NotFoundException.class);
    }
}
