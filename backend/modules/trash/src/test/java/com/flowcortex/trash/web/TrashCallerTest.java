package com.flowcortex.trash.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class TrashCallerTest {

    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final TrashCaller caller = new TrashCaller(userDirectory);

    @Test
    void requireReturnsUserIdWhenPresent() {
        UUID id = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(id.toString());
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(id);
        when(userDirectory.findById(id)).thenReturn(Optional.of(user));

        assertThat(caller.require(jwt)).isEqualTo(id);
    }

    @Test
    void requireThrowsNotFoundWhenUserMissing() {
        UUID id = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(id.toString());
        when(userDirectory.findById(id)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> caller.require(jwt)).isInstanceOf(NotFoundException.class);
    }
}
