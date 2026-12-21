package com.flowcortex.connector.web;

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

class ConnectorMemberTest {

    private final UserDirectory directory = mock(UserDirectory.class);
    private final ConnectorMember member = new ConnectorMember(directory);

    @Test
    void idResolvesExistingUserAndThrowsNotFoundWhenMissing() {
        UUID id = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(id.toString());
        CurrentUser user = new CurrentUser(id, id, "u@example.com", "User", "MEMBER", "ACTIVE", true, false);
        when(directory.findById(id)).thenReturn(Optional.of(user));

        assertThat(member.id(jwt)).isEqualTo(id);

        when(directory.findById(id)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> member.id(jwt)).isInstanceOf(NotFoundException.class);
    }
}
