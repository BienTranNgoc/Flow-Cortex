package com.flowcortex.support.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingRead;
import com.flowcortex.settings.api.SettingSource;
import com.flowcortex.settings.api.Settings;
import com.flowcortex.support.config.SupportLifecycleSettings;
import com.flowcortex.support.request.RequestRepository.ClaimedReplyMail;
import com.flowcortex.support.request.RequestRepository.DueReplyMail;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

class ReplyMailSweepTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final RequestRepository requests = mock(RequestRepository.class);
    private final Settings settings = mock(Settings.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ReplyMailSweep sweep = new ReplyMailSweep(requests, settings, events,
            mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(1));

    @Test
    void nameAndInterval() {
        assertThat(sweep.name()).isEqualTo("support.reply-mail-sweep");
        assertThat(sweep.interval()).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void disabledSweepSkipsWithoutReadingDueMails() {
        when(settings.get(SupportLifecycleSettings.REPLY_MAIL_ENABLED))
                .thenReturn(new SettingRead<>(false, false, SettingSource.STORED));

        sweep.run();

        verifyNoInteractions(requests, events);
    }

    @Test
    void sweepHandlesQueuedMessageGoneAndLostOutcomes() {
        when(settings.get(SupportLifecycleSettings.REPLY_MAIL_ENABLED))
                .thenReturn(new SettingRead<>(true, true, SettingSource.STORED));

        UUID queuedReq = UUID.randomUUID();
        UUID queuedMsg = UUID.randomUUID();
        UUID queuedRequester = UUID.randomUUID();
        UUID goneReq = UUID.randomUUID();
        UUID goneMsg = UUID.randomUUID();
        UUID lostReq = UUID.randomUUID();
        Instant due = NOW.minusSeconds(30);

        when(requests.dueReplyMails(NOW, ReplyMailSweep.BATCH)).thenReturn(List.of(
                new DueReplyMail(queuedReq, due),
                new DueReplyMail(goneReq, due),
                new DueReplyMail(lostReq, due)));

        when(requests.claimReplyMail(queuedReq, due))
                .thenReturn(Optional.of(new ClaimedReplyMail(queuedReq, 12L, queuedRequester, "vi", queuedMsg)));
        when(requests.findRequestIdOfMessage(queuedMsg)).thenReturn(Optional.of(queuedReq));

        when(requests.claimReplyMail(goneReq, due))
                .thenReturn(Optional.of(new ClaimedReplyMail(goneReq, 13L, UUID.randomUUID(), "en", goneMsg)));
        when(requests.findRequestIdOfMessage(goneMsg)).thenReturn(Optional.empty());

        when(requests.claimReplyMail(lostReq, due)).thenReturn(Optional.empty());

        sweep.run();

        ArgumentCaptor<SupportReplyMailRequested> captor = ArgumentCaptor.forClass(SupportReplyMailRequested.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue())
                .isEqualTo(new SupportReplyMailRequested(queuedReq, queuedMsg, queuedRequester, 12L, "vi"));
    }
}
