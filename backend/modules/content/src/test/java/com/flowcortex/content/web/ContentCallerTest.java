package com.flowcortex.content.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class ContentCallerTest {

    private final UserDirectory users = mock(UserDirectory.class);
    private final ContentCaller caller = new ContentCaller(users);

    private static Jwt jwt(UUID subject) {
        return new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("sub", subject.toString()));
    }

    @Test
    void requireReturnsLiveUserIdAndThrowsNotFoundWhenAbsent() {
        UUID id = UUID.randomUUID();
        CurrentUser user = new CurrentUser(id, id, "staff@nodi.dev", "Staff", "ADMIN", "ACTIVE", true, false);
        when(users.findById(id)).thenReturn(Optional.of(user));

        assertThat(caller.require(jwt(id))).isEqualTo(id);

        UUID missing = UUID.randomUUID();
        when(users.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> caller.require(jwt(missing))).isInstanceOf(NotFoundException.class);
    }
}
