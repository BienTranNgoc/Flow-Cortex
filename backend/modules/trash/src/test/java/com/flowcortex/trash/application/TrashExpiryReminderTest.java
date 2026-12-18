package com.flowcortex.trash.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.mail.api.MailOutcome;
import com.flowcortex.mail.api.Mailer;
import com.flowcortex.mail.api.OutgoingMail;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashProvider;
import com.flowcortex.trash.infrastructure.TrashEntryStore;
import com.flowcortex.trash.infrastructure.TrashEntryStore.ClaimedEntry;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

class TrashExpiryReminderTest {

    private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");

    private final TrashEntryStore store = mock(TrashEntryStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final Mailer mailer = mock(Mailer.class);

    @Test
    void theSwitchOnWithoutAPublicUrlFailsNamingTheProperty() {
        assertThatThrownBy(() -> reminder(true, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("flowcortex.app.public-url");
        assertThatThrownBy(() -> reminder(true, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("flowcortex.app.public-url");
    }

    @Test
    void theSwitchOffNeedsNoPublicUrl() {
        assertThatCode(() -> reminder(false, "")).doesNotThrowAnyException();
    }

    @Test
    void exposesJobMetadataAndDoesNothingWhenDisabledOrEmpty() {
        TrashExpiryReminder off = reminder(false, "");
        assertThat(off.name()).isEqualTo("trash.expiry-reminder");
        assertThat(off.interval()).isEqualTo(Duration.ofHours(1));

        off.run();
        verifyNoInteractions(store, events, users, mailer);

        TrashExpiryReminder on = reminder(true, "https://app.example.com/");
        when(store.claimForReminder(any(), any(), any(), anyInt())).thenReturn(List.of());
        on.run();
        verifyNoInteractions(events, users, mailer);
    }

    @Test
    void claimsEntriesPublishesNotificationsAndSendsMailsHandlingOutcomesAndErrors() {
        UUID owner1 = UUID.randomUUID();
        UUID owner2 = UUID.randomUUID();
        UUID owner3 = UUID.randomUUID();
        UUID owner4 = UUID.randomUUID();
        UUID owner5 = UUID.randomUUID();

        when(store.claimForReminder(any(), any(), any(), anyInt())).thenReturn(List.of(
                new ClaimedEntry(owner1, NOW.minus(Duration.ofDays(28))),
                new ClaimedEntry(owner1, NOW.minus(Duration.ofDays(29))),
                new ClaimedEntry(owner1, NOW.minus(Duration.ofDays(27))),
                new ClaimedEntry(owner2, NOW.minus(Duration.ofDays(28))),
                new ClaimedEntry(owner3, NOW.minus(Duration.ofDays(28))),
                new ClaimedEntry(owner4, NOW.minus(Duration.ofDays(28))),
                new ClaimedEntry(owner5, NOW.minus(Duration.ofDays(28)))));

        when(users.findEmailsByIds(any())).thenReturn(Map.of(
                owner1, "one@example.com",
                owner2, "two@example.com",
                owner3, "three@example.com",
                owner4, "four@example.com"));

        when(mailer.send(any())).thenAnswer(inv -> {
            OutgoingMail mail = inv.getArgument(0);
            if (mail.to().equals("one@example.com")) {
                return MailOutcome.SENT;
            }
            if (mail.to().equals("two@example.com")) {
                return MailOutcome.SUPPRESSED;
            }
            if (mail.to().equals("three@example.com")) {
                return MailOutcome.FAILED;
            }
            throw new RuntimeException("smtp down");
        });

        TrashExpiryReminder job = reminder(true, "https://app.example.com/");
        job.run();

        ArgumentCaptor<NotificationRequested> eventCaptor = ArgumentCaptor.forClass(NotificationRequested.class);
        verify(events, times(5)).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getAllValues()).first().satisfies(n -> {
            assertThat(n.memberId()).isEqualTo(owner1);
            assertThat(n.args().getFirst()).isEqualTo(3);
        });

        ArgumentCaptor<OutgoingMail> mailCaptor = ArgumentCaptor.forClass(OutgoingMail.class);
        verify(mailer, times(4)).send(mailCaptor.capture());
        assertThat(mailCaptor.getAllValues()).first().satisfies(m ->
                assertThat(m.values().getLast()).isEqualTo("https://app.example.com/trash"));
    }

    @Test
    void mailLookupFailureDoesNotThrow() {
        UUID owner = UUID.randomUUID();
        when(store.claimForReminder(any(), any(), any(), anyInt()))
                .thenReturn(List.of(new ClaimedEntry(owner, NOW.minus(Duration.ofDays(28)))));
        when(users.findEmailsByIds(any())).thenThrow(new RuntimeException("directory down"));

        TrashExpiryReminder job = reminder(true, "https://app.example.com");
        assertThatCode(job::run).doesNotThrowAnyException();
        verifyNoInteractions(mailer);
    }

    private TrashExpiryReminder reminder(boolean enabled, String publicUrl) {
        TrashProperties properties = new TrashProperties(enabled, Duration.ofDays(30), Duration.ofDays(3),
                Duration.ofHours(1), Duration.ofHours(1));
        TrashProvider reminding = new TrashProvider() {
            @Override
            public String type() {
                return "doc";
            }

            @Override
            public int purgeRank() {
                return 10;
            }

            @Override
            public boolean remindsBeforeExpiry() {
                return true;
            }

            @Override
            public RestoreOutcome restore(TrashItemRef item) {
                return new RestoreOutcome.Restored();
            }

            @Override
            public PurgeOutcome purge(TrashItemRef item) {
                return new PurgeOutcome.Purged();
            }
        };
        return new TrashExpiryReminder(store, new TrashProviders(List.of(reminding)), properties,
                Clock.fixed(NOW, ZoneOffset.UTC), mock(PlatformTransactionManager.class), events,
                users, mailer, publicUrl);
    }
}
