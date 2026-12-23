package com.flowcortex.connector.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorConnection;
import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.application.ConnectorListing.Item;
import com.flowcortex.connector.application.google.GoogleProperties;
import com.flowcortex.connector.application.slack.SlackProperties;
import com.flowcortex.connector.application.telegram.TelegramProperties;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

class ConnectorOverviewServiceTest {

    private final UserDirectory users = mock(UserDirectory.class);
    private final ConnectorCredentials credentials = mock(ConnectorCredentials.class);
    private final ConnectorAccess access = new ConnectorAccess(users, credentials);
    private final UUID member = UUID.randomUUID();

    private static ConnectorConnection row(String provider, boolean active, boolean usageEnabled,
            Map<String, Object> metadata) {
        return new ConnectorConnection(provider, List.of(), metadata, null, active, usageEnabled, null, Instant.EPOCH,
                Instant.EPOCH);
    }

    private static GoogleProperties google(boolean enabled) {
        return new GoogleProperties(enabled, enabled ? "cid" : null, enabled ? "secret" : null,
                enabled ? "https://app.example.com/callback" : null, null, null, null, null, null, null);
    }

    private ConnectorOverviewService service(boolean googleOn, boolean telegramOn) {
        return new ConnectorOverviewService(access, credentials, google(googleOn),
                new TelegramProperties(telegramOn, null, null, null), new SlackProperties(false, null));
    }

    private void memberExists() {
        when(users.findById(member)).thenReturn(Optional.of(
                new CurrentUser(member, member, "m@example.com", "M", "MEMBER", "ACTIVE", true, false)));
    }

    private static void assertRefusal(Runnable call, Reason reason) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ConnectorException.class,
                e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    void theDirectoryFollowsTheSwitchesOfTheServer() {
        assertThat(service(true, false).directory())
                .filteredOn(e -> e.key().equals("telegram")).extracting(e -> e.state()).containsExactly("turned_off");
    }

    @Test
    void settingUsageOffWritesOnceAndAnswersTheReReadItem() {
        memberExists();
        ConnectorConnection before = row("telegram", true, true, Map.of("botUsername", "nodi_bot"));
        ConnectorConnection after = row("telegram", true, false, Map.of("botUsername", "nodi_bot"));
        when(credentials.find(member, "telegram")).thenReturn(Optional.of(before), Optional.of(after));
        when(credentials.setUsageEnabled(member, "telegram", false)).thenReturn(true);

        Item item = service(true, true).setUsage(member, "telegram", false);

        assertThat(item.usageEnabled()).isFalse();
        assertThat(item.account()).isEqualTo("nodi_bot");
        verify(credentials).setUsageEnabled(member, "telegram", false);
    }

    @Test
    void aMalformedProviderIsNotConnectedAndNothingIsWritten() {
        memberExists();

        assertRefusal(() -> service(true, true).setUsage(member, "Bad!", true), Reason.NOT_CONNECTED);

        verify(credentials, never()).setUsageEnabled(any(), any(), anyBoolean());
    }

    @Test
    void aSwitchedOffGoogleWithoutARowIsTurnedOffBeforeTheRowIsRead() {
        memberExists();

        assertRefusal(() -> service(false, true).setUsage(member, "google", true), Reason.TURNED_OFF);

        verifyNoInteractions(credentials);
    }

    @Test
    void anInactiveGoogleRowIsNotConnectedAndKeepsItsUsage() {
        memberExists();
        when(credentials.find(member, "google"))
                .thenReturn(Optional.of(row("google", false, false, Map.of("email", "ana@example.com"))));

        assertRefusal(() -> service(true, true).setUsage(member, "google", true), Reason.NOT_CONNECTED);

        verify(credentials, never()).setUsageEnabled(any(), any(), anyBoolean());
    }

    @Test
    void aRowRevokedAfterTheGateIsNotConnected() {
        memberExists();
        when(credentials.find(member, "telegram"))
                .thenReturn(Optional.of(row("telegram", true, true, Map.of("botUsername", "nodi_bot"))));
        when(credentials.setUsageEnabled(member, "telegram", false)).thenReturn(false);

        assertRefusal(() -> service(true, true).setUsage(member, "telegram", false), Reason.NOT_CONNECTED);
    }

    @Test
    void aRowRevokedBetweenTheWriteAndTheReReadIsNotConnected() {
        memberExists();
        when(credentials.find(member, "telegram"))
                .thenReturn(Optional.of(row("telegram", true, true, Map.of("botUsername", "nodi_bot"))),
                        Optional.empty());
        when(credentials.setUsageEnabled(member, "telegram", false)).thenReturn(true);

        assertRefusal(() -> service(true, true).setUsage(member, "telegram", false), Reason.NOT_CONNECTED);
    }

    @Test
    void anActiveRowOfAnUnknownKindIsNotConnectedAndNeverWritten() {
        memberExists();
        when(credentials.find(member, "discord"))
                .thenReturn(Optional.of(row("discord", true, true, Map.of("team", "T1"))));

        assertRefusal(() -> service(true, true).setUsage(member, "discord", false), Reason.NOT_CONNECTED);

        verify(credentials, never()).setUsageEnabled(any(), any(), anyBoolean());
    }

    @Test
    void theUsageOfASwitchedOffSlackIsRefusedBeforeAnyCredentialIsRead() {
        memberExists();

        assertRefusal(() -> service(true, true).setUsage(member, "slack", true), Reason.TURNED_OFF);

        verifyNoInteractions(credentials);
    }

    @Test
    void aSuspendedMemberIsRefusedBeforeAnyCredentialIsRead() {
        when(users.findById(member)).thenThrow(new AccessDeniedException("suspended"));

        assertRefusal(() -> service(true, true).setUsage(member, "telegram", true), Reason.SUSPENDED);

        verifyNoInteractions(credentials);
    }

    @Test
    void aSuspendedMemberWithAMalformedProviderIsSuspendedNotNotConnected() {
        when(users.findById(member)).thenThrow(new AccessDeniedException("suspended"));

        assertRefusal(() -> service(true, true).setUsage(member, "Bad!", true), Reason.SUSPENDED);

        verifyNoInteractions(credentials);
    }

    @Test
    void theListKeepsTheStoreOrderAndDropsARowItCannotClassify() {
        when(credentials.list(member, true)).thenReturn(List.of(
                row("google", false, true, Map.of("email", "ana@example.com")),
                row("notion-main", true, true, Map.of("kind", "http", "label", "Notion")),
                row("discord", true, true, Map.of()),
                row("telegram", true, false, Map.of("botUsername", "nodi_bot"))));

        List<Item> items = service(true, true).list(member);

        assertThat(items).extracting(Item::provider).containsExactly("google", "notion-main", "telegram");
        assertThat(items).extracting(Item::state).containsExactly("needs_reconnect", "connected", "connected");
    }
}
