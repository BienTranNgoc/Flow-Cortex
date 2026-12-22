package com.flowcortex.notification.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailCategory;
import com.flowcortex.mail.api.MailSubscriptions;
import com.flowcortex.notification.api.NotificationTypes;
import com.flowcortex.notification.preferences.PreferencesService.Preferences;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PreferencesServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-11T09:00:00Z");

    private final PreferencesRepository repository = mock(PreferencesRepository.class);
    private final MailSubscriptions subscriptions = mock(MailSubscriptions.class);
    private final PreferencesService service = new PreferencesService(repository, subscriptions,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final UUID userId = UUID.randomUUID();

    @Test
    void getCombinesInAppAndMailSubscriptions() {
        when(repository.inApp(userId)).thenReturn(false);
        when(subscriptions.subscribed(userId, MailCategory.CARE)).thenReturn(true);
        when(subscriptions.subscribed(userId, MailCategory.PROMOTIONAL)).thenReturn(false);

        Preferences result = service.get(userId);

        assertThat(result).isEqualTo(new Preferences(false, true, false, false, false, false));
    }

    @Test
    void updateAppliesOnlyProvidedFieldsAndReturnsCurrentPreferences() {
        when(repository.inApp(userId)).thenReturn(false);
        when(subscriptions.subscribed(userId, MailCategory.CARE)).thenReturn(false);
        when(subscriptions.subscribed(userId, MailCategory.PROMOTIONAL)).thenReturn(true);

        when(repository.type(userId, NotificationTypes.NEW_FOLLOWER)).thenReturn(true);
        when(repository.type(userId, NotificationTypes.POST_LIKE)).thenReturn(true);

        Preferences result = service.update(userId, new PreferencePatch(false, false, true, true, false, null));

        verify(repository).setInApp(userId, false, NOW);
        verify(repository).setType(userId, NotificationTypes.NEW_FOLLOWER, true, NOW);
        verify(repository).setType(userId, NotificationTypes.POST_REPLY, false, NOW);
        verify(repository, never()).setType(eq(userId), eq(NotificationTypes.POST_LIKE), anyBoolean(), any());
        verify(subscriptions).setSubscribed(userId, MailCategory.CARE, false);
        verify(subscriptions).setSubscribed(userId, MailCategory.PROMOTIONAL, true);
        assertThat(result).isEqualTo(new Preferences(false, false, true, true, false, true));
    }

    @Test
    void updateWithNullFieldsSkipsWrites() {
        when(repository.inApp(userId)).thenReturn(true);
        when(subscriptions.subscribed(userId, MailCategory.CARE)).thenReturn(true);
        when(subscriptions.subscribed(userId, MailCategory.PROMOTIONAL)).thenReturn(true);

        when(repository.type(eq(userId), any())).thenReturn(true);

        Preferences result = service.update(userId, new PreferencePatch(null, null, null, null, null, null));

        verify(repository).inApp(userId);
        verify(repository, times(3)).type(eq(userId), any());
        verify(subscriptions).subscribed(userId, MailCategory.CARE);
        verify(subscriptions).subscribed(userId, MailCategory.PROMOTIONAL);
        verifyNoMoreInteractions(repository, subscriptions);
        assertThat(result).isEqualTo(new Preferences(true, true, true, true, true, true));
    }
}
