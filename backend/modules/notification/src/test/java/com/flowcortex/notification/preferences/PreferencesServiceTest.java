package com.flowcortex.notification.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailCategory;
import com.flowcortex.mail.api.MailSubscriptions;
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

        assertThat(result).isEqualTo(new Preferences(false, true, false, false));
    }

    @Test
    void updateAppliesOnlyProvidedFieldsAndReturnsCurrentPreferences() {
        when(repository.inApp(userId)).thenReturn(false);
        when(subscriptions.subscribed(userId, MailCategory.CARE)).thenReturn(false);
        when(subscriptions.subscribed(userId, MailCategory.PROMOTIONAL)).thenReturn(true);

        when(repository.newFollower(userId)).thenReturn(true);

        Preferences result = service.update(userId, new PreferencePatch(false, false, true, true));

        verify(repository).setInApp(userId, false, NOW);
        verify(repository).setNewFollower(userId, true, NOW);
        verify(subscriptions).setSubscribed(userId, MailCategory.CARE, false);
        verify(subscriptions).setSubscribed(userId, MailCategory.PROMOTIONAL, true);
        assertThat(result).isEqualTo(new Preferences(false, false, true, true));
    }

    @Test
    void updateWithNullFieldsSkipsWrites() {
        when(repository.inApp(userId)).thenReturn(true);
        when(subscriptions.subscribed(userId, MailCategory.CARE)).thenReturn(true);
        when(subscriptions.subscribed(userId, MailCategory.PROMOTIONAL)).thenReturn(true);

        when(repository.newFollower(userId)).thenReturn(true);

        Preferences result = service.update(userId, new PreferencePatch(null, null, null, null));

        verify(repository).inApp(userId);
        verify(repository).newFollower(userId);
        verify(subscriptions).subscribed(userId, MailCategory.CARE);
        verify(subscriptions).subscribed(userId, MailCategory.PROMOTIONAL);
        verifyNoMoreInteractions(repository, subscriptions);
        assertThat(result).isEqualTo(new Preferences(true, true, true, true));
    }
}
