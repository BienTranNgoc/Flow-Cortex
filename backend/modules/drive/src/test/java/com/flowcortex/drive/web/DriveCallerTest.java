package com.flowcortex.drive.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.drive.web.DriveCaller.Caller;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.space.api.SessionSpaces;
import com.flowcortex.space.api.SpaceContext;
import com.flowcortex.space.api.SpaceRole;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class DriveCallerTest {

    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final SessionSpaces sessionSpaces = mock(SessionSpaces.class);
    private final DriveCaller driveCaller = new DriveCaller(userDirectory, sessionSpaces);

    @Test
    void requireResolvesUserAndPersonalSpaceFromJwtSubject() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(userId.toString());
        CurrentUser user = new CurrentUser(userId, userId, "u@example.com", "User", "MEMBER", "ACTIVE", true, false);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
        when(sessionSpaces.sessionSpace(userId)).thenReturn(new SpaceContext(spaceId, SpaceRole.MANAGER));

        Caller caller = driveCaller.require(jwt);

        assertThat(caller).isEqualTo(new Caller(userId, spaceId));
    }

    @Test
    void requireThrowsNotFoundWhenUserMissing() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> driveCaller.require(jwt))
                .isInstanceOfSatisfying(NotFoundException.class, e -> {
                    assertThat(e.getDetail().code()).isEqualTo("user.current.notFound");
                    assertThat(e.getDetail().args()).containsExactly(userId);
                });

        verifyNoInteractions(sessionSpaces);
    }
}
