package com.flowcortex.chat.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.chat.config.ChatSwitch;
import com.flowcortex.chat.web.AdminChatSettingsController.AdminSettings;
import com.flowcortex.chat.web.AdminChatSettingsController.SettingsUpdate;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class AdminChatSettingsControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private final ChatCaller caller = mock(ChatCaller.class);
    private final ChatSwitch chatSwitch = mock(ChatSwitch.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final AdminChatSettingsController controller = new AdminChatSettingsController(
            caller, chatSwitch, users, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void settingsAndUpdateResolveUpdatedByEmailOrNull() {
        when(chatSwitch.stamp()).thenReturn(new ChatSwitch.Stamp(null, null));
        when(chatSwitch.consoleEnabled()).thenReturn(true);

        AdminSettings neverFlipped = controller.settings();
        assertThat(neverFlipped).isEqualTo(new AdminSettings(true, null, null));

        UUID adminId = UUID.randomUUID();
        Jwt jwt = mock(Jwt.class);
        CurrentUser admin = mock(CurrentUser.class);
        when(admin.id()).thenReturn(adminId);
        when(caller.require(jwt)).thenReturn(admin);
        when(chatSwitch.stamp()).thenReturn(new ChatSwitch.Stamp(adminId, NOW));
        when(chatSwitch.consoleEnabled()).thenReturn(false);
        when(users.findEmailsByIds(List.of(adminId))).thenReturn(Map.of(adminId, "admin@example.com"));

        AdminSettings updated = controller.update(jwt, new SettingsUpdate(false));

        verify(chatSwitch).setConsole(false, adminId, NOW);
        assertThat(updated).isEqualTo(new AdminSettings(false, "admin@example.com", NOW));
    }
}
