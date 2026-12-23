package com.flowcortex.notification.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.notification.preferences.PreferencesController.PatchBody;
import com.flowcortex.notification.preferences.PreferencesController.PreferencesView;
import com.flowcortex.notification.preferences.PreferencesService.Preferences;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

class PreferencesControllerTest {

    private final PreferencesService service = mock(PreferencesService.class);
    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final MessageSource messages = mock(MessageSource.class);
    private final PreferencesController controller = new PreferencesController(service, userDirectory, messages);
    private final UUID userId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    private void currentUserExists() {
        CurrentUser user = mock(CurrentUser.class);
        when(user.id()).thenReturn(userId);
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.of(user));
    }

    @Test
    void unknownUserIsNotFound() {
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.get(jwt)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(service);
    }

    @Test
    void getReturnsCurrentPreferencesView() {
        currentUserExists();
        when(service.get(userId)).thenReturn(new Preferences(true, false, true, false, true, false));

        PreferencesView view = controller.get(jwt);

        assertThat(view).isEqualTo(new PreferencesView(true, false, true, false, true, false));
    }

    @Test
    void updateAppliesValidPatchAndReturnsView() {
        currentUserExists();
        when(service.update(userId, new PreferencePatch(false, null, true, null, null, null)))
                .thenReturn(new Preferences(false, true, true, true, true, true));

        PreferencesView view = controller.update(jwt, Map.of("inApp", false, "marketingEmail", true), Locale.ENGLISH);

        assertThat(view).isEqualTo(new PreferencesView(false, true, true, true, true, true));
        assertThat(new PatchBody(false, null, true, null, null, null).inApp()).isFalse();
    }

    @Test
    void emptyBodyIsRefusedWithEmptyMessage() {
        currentUserExists();
        when(messages.getMessage("notification.preferences.empty", null, Locale.ENGLISH))
                .thenReturn("Request body must not be empty");

        assertThatThrownBy(() -> controller.update(jwt, Map.of(), Locale.ENGLISH))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> {
                    LocalizedStatusException lse = (LocalizedStatusException) ex;
                    assertThat(lse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(lse.getBody().getProperties())
                            .containsEntry("errors", Map.of("body", "Request body must not be empty"));
                });
        verifyNoInteractions(service);
    }

    @Test
    void invalidFieldIsRefusedWithInvalidFieldMessage() {
        currentUserExists();
        when(messages.getMessage("notification.preferences.invalid", new Object[] {"digest"}, Locale.ENGLISH))
                .thenReturn("Invalid field: digest");

        assertThatThrownBy(() -> controller.update(jwt, Map.of("digest", true), Locale.ENGLISH))
                .isInstanceOf(LocalizedStatusException.class)
                .satisfies(ex -> {
                    LocalizedStatusException lse = (LocalizedStatusException) ex;
                    assertThat(lse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(lse.getBody().getProperties())
                            .containsEntry("errors", Map.of("digest", "Invalid field: digest"));
                });
        verify(messages).getMessage("notification.preferences.invalid", new Object[] {"digest"}, Locale.ENGLISH);
        verifyNoInteractions(service);
    }
}
