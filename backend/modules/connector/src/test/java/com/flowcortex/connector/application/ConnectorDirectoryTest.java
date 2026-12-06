package com.flowcortex.connector.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.connector.application.ConnectorDirectory.Entry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConnectorDirectoryTest {

    private static Entry entry(List<Entry> entries, String key) {
        return entries.stream().filter(e -> e.key().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void listsEightEntriesInCatalogueOrderWithTheirLabelsAndAuth() {
        List<Entry> entries = ConnectorDirectory.entries(true, true);

        assertThat(entries).extracting(Entry::key)
                .containsExactly("google", "telegram", "http", "gmail", "zalo", "facebook", "tiktok", "youtube");
        assertThat(entries).extracting(Entry::label)
                .containsExactly("Google", "Telegram", "Custom API", "Gmail", "Zalo", "Facebook", "TikTok", "YouTube");
        assertThat(entries).extracting(Entry::auth)
                .containsExactly("oauth2", "bot_token", "api_key", null, null, null, null, null);
        assertThat(entries).extracting(Entry::state)
                .containsExactly("available", "available", "available", "coming_soon", "coming_soon", "coming_soon",
                        "coming_soon", "coming_soon");
    }

    @Test
    void aSwitchedOffGoogleIsTurnedOffAndTheRestIsUnchanged() {
        List<Entry> entries = ConnectorDirectory.entries(false, true);

        assertThat(entry(entries, "google").state()).isEqualTo("turned_off");
        assertThat(entry(entries, "telegram").state()).isEqualTo("available");
        assertThat(entry(entries, "http").state()).isEqualTo("available");
    }

    @Test
    void aSwitchedOffTelegramIsTurnedOffAndTheRestIsUnchanged() {
        List<Entry> entries = ConnectorDirectory.entries(true, false);

        assertThat(entry(entries, "google").state()).isEqualTo("available");
        assertThat(entry(entries, "telegram").state()).isEqualTo("turned_off");
    }

    @Test
    void theCustomApiHasNoSwitchAndComingSoonEntriesStayComingSoon() {
        List<Entry> entries = ConnectorDirectory.entries(false, false);

        assertThat(entry(entries, "http").state()).isEqualTo("available");
        assertThat(entries.subList(3, entries.size())).extracting(Entry::state).containsOnly("coming_soon");
    }

    @Test
    void googleAndTelegramFollowTheirOwnSwitch() {
        assertThat(ConnectorDirectory.switchOn("google", true, false)).isTrue();
        assertThat(ConnectorDirectory.switchOn("google", false, true)).isFalse();
        assertThat(ConnectorDirectory.switchOn("telegram", false, true)).isTrue();
        assertThat(ConnectorDirectory.switchOn("telegram", true, false)).isFalse();
    }

    @Test
    void aCustomApiKeyHasNoSwitch() {
        assertThat(ConnectorDirectory.switchOn("notion-main", false, false)).isTrue();
    }
}
