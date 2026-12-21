package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.personal.MemberContext;
import com.flowcortex.chat.personal.Stage;
import com.flowcortex.chat.web.OpeningController.Opening;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class OpeningAndCallerTest {

    @Test
    void callerResolvesJwtSubjectOrThrowsNotFound() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        when(jwt.getSubject()).thenReturn(userId.toString());

        UserDirectory directory = mock(UserDirectory.class);
        CurrentUser user = mock(CurrentUser.class);
        when(directory.findById(userId)).thenReturn(Optional.of(user), Optional.empty());

        ChatCaller caller = new ChatCaller(directory);
        assertThat(caller.require(jwt)).isSameAs(user);
        assertThatThrownBy(() -> caller.require(jwt)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void openingReturnsWireStageForCurrentMember() {
        UUID userId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(userId);

        ChatCaller caller = mock(ChatCaller.class);
        when(caller.require(jwt)).thenReturn(user);
        MemberContext members = mock(MemberContext.class);
        when(members.stage(userId)).thenReturn(Stage.ACTIVATING);

        OpeningController controller = new OpeningController(members, caller);
        assertThat(controller.opening(jwt)).isEqualTo(new Opening("activating"));
    }
}
