package com.flowcortex.user.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.PreferencesView;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountPreferencesImplTest {

    private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");

    private final AccountPreferenceRepository repository = mock(AccountPreferenceRepository.class);
    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final AccountPreferencesImpl service = new AccountPreferencesImpl(repository, userDirectory,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void getReturnsDefaultsWhenRowAbsentAndStoredWhenPresent() {
        UUID userId = UUID.randomUUID();
        when(userDirectory.findById(userId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(repository.findById(userId)).thenReturn(Optional.empty());

        PreferencesView empty = service.get(userId);
        assertThat(empty.locale()).isNull();
        assertThat(empty.ui()).isEqualTo(UiPreferences.EMPTY);
        assertThat(empty.privacy()).isEqualTo(PreferenceMerge.withDefaults(PrivacySettings.EMPTY));

        AccountPreference row = new AccountPreference();
        row.setLocale("vi", NOW);
        row.setUi("{\"theme\":\"dark\"}", NOW);
        row.setPrivacy("{\"stats\":\"hide\"}", NOW);
        when(repository.findById(userId)).thenReturn(Optional.of(row));

        PreferencesView saved = service.get(userId);
        assertThat(saved.locale()).isEqualTo("vi");
        assertThat(saved.ui()).isEqualTo(new UiPreferences(Theme.DARK, null));
        assertThat(saved.privacy().stats()).isEqualTo(StatsVisibility.HIDE);
    }

    @Test
    void getThrowsNotFoundWhenUserMissing() {
        UUID userId = UUID.randomUUID();
        when(userDirectory.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(userId)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void setLocaleValidatesAndPersists() {
        UUID userId = UUID.randomUUID();
        assertThatThrownBy(() -> service.setLocale(userId, "fr")).isInstanceOf(IllegalArgumentException.class);

        AccountPreference row = new AccountPreference();
        when(userDirectory.findById(userId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(repository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(row));

        service.setLocale(userId, "en");
        verify(repository).insertIfAbsent(userId, NOW);
        assertThat(row.getLocale()).isEqualTo("en");
    }

    @Test
    void mergeUiAndMergePrivacyUpdateStoredJson() {
        UUID userId = UUID.randomUUID();
        AccountPreference row = new AccountPreference();
        row.setUi("{\"theme\":\"light\"}", NOW);
        row.setPrivacy("{\"profile\":\"only_me\"}", NOW);
        when(userDirectory.findById(userId)).thenReturn(Optional.of(mock(CurrentUser.class)));
        when(repository.findByUserIdForUpdate(userId)).thenReturn(Optional.of(row));

        UiPreferences ui = service.mergeUi(userId, new UiPreferences(null, SidebarMode.RAIL));
        assertThat(ui).isEqualTo(new UiPreferences(Theme.LIGHT, SidebarMode.RAIL));
        assertThat(row.getUi()).contains("light").contains("rail");

        PrivacySettings privacy = service.mergePrivacy(userId,
                new PrivacySettings(null, null, null, StatsVisibility.HIDE));
        assertThat(privacy.profile()).isEqualTo(Visibility.ONLY_ME);
        assertThat(privacy.stats()).isEqualTo(StatsVisibility.HIDE);
        assertThat(row.getPrivacy()).contains("only_me").contains("hide");
    }
}
