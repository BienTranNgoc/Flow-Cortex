package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.SlackConnector;
import com.flowcortex.connector.api.TelegramConnector;
import com.flowcortex.connector.api.TelegramMedia;
import com.flowcortex.connector.api.TelegramMessage;
import com.flowcortex.mail.api.MailKey;
import com.flowcortex.mail.api.MailOutcome;
import com.flowcortex.mail.api.Mailer;
import com.flowcortex.mail.api.OutgoingMail;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.RunStartGuard.StartContext;
import com.flowcortex.workflow.api.RunStartGuard.StepDef;
import com.flowcortex.workflow.application.DeliveryLedger.Outcome;
import com.flowcortex.workflow.application.DeliveryLedger.Permit;
import com.flowcortex.workflow.application.provider.DubProperties;
import com.flowcortex.workflow.domain.RunStep;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.RunStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** The three delivery steps over mocked connectors and a mocked ledger; {@code DeliveryStepsIT} runs the real ledger. */
class DeliveryStepExecutorTest {

    private static final UUID RUNNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();
    private static final String PDF_OUTPUT = "[{\"name\":\"report.pdf\",\"bucket\":\"media\",\"objectKey\":\"runs/r/a/"
            + "report.pdf\",\"mime\":\"application/pdf\",\"bytes\":3}]";

    private final TelegramConnector telegram = mock(TelegramConnector.class);
    private final SlackConnector slack = mock(SlackConnector.class);
    private final Mailer mailer = mock(Mailer.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final DeliveryLedger ledger = mock(DeliveryLedger.class);
    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final RunStepRepository steps = mock(RunStepRepository.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final DeliverySteps delivery = delivery(new DeliveryProperties(true, true, true, 20));

    @SuppressWarnings("unchecked")
    private DeliverySteps delivery(DeliveryProperties properties) {
        return new DeliverySteps(List.of(new TelegramDeliveryChannel(telegram, properties),
                new EmailDeliveryChannel(users, mailer, properties, "https://app.example/"),
                new SlackDeliveryChannel(slack, properties)), ledger, runs, steps, media, mock(DubProperties.class),
                mock(ObjectProvider.class));
    }

    @BeforeEach
    void aRunnerWithEveryChannelReady() {
        when(runs.findById(RUN)).thenReturn(Optional.of(new WorkflowRun(RUN, WORKFLOW, RUNNER, "in", Instant.EPOCH)));
        when(ledger.begin(any(), any(), any(), anyInt())).thenReturn(Permit.SEND);
        when(telegram.available()).thenReturn(true);
        when(slack.available()).thenReturn(true);
        when(users.findConfirmedEmail(RUNNER)).thenReturn(Optional.of("runner@example.com"));
        when(mailer.available()).thenReturn(true);
        when(mailer.send(any())).thenReturn(MailOutcome.SENT);
        when(media.isDownloadable("media")).thenReturn(true);
    }

    private String run(String type, String input, String config) {
        StepExecutor executor = delivery.executors().stream().filter(step -> step.type().equals(type)).findFirst()
                .orElseThrow();
        return executor.execute(new StepContext(RUN, UUID.randomUUID(), 3, type, (short) 1, input, config, null));
    }

    private void assertFails(String type, String input, String config, String code) {
        assertThatThrownBy(() -> run(type, input, config)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo(code));
    }

    private void anEarlierStepStored(String outputs) {
        when(steps.findByRunIdOrderByStepOrderAsc(RUN)).thenReturn(List.of(RunStep.reused(UUID.randomUUID(), RUN,
                (short) 2, "pdf.export", null, null, null, "{}", outputs, Instant.EPOCH, Instant.EPOCH, null, null,
                null, 0)));
    }

    private TelegramMessage sentToTelegram() {
        ArgumentCaptor<TelegramMessage> message = ArgumentCaptor.captor();
        verify(telegram).send(eq(RUNNER), message.capture());
        return message.getValue();
    }

    @Test
    void telegramGetsTheEscapedTextAtTheRunnersOwnDefaultChat() {
        String output = run("telegram.deliver", "{\"text\":\"<b>1 & 2</b>\"}", null);

        assertThat(sentToTelegram()).isEqualTo(new TelegramMessage(null, "&lt;b&gt;1 &amp; 2&lt;/b&gt;", null,
                TelegramMessage.ParseMode.HTML));
        assertThat(output).isEqualTo("{\"channel\":\"telegram\",\"sent\":true}");
        verify(ledger).finish(any(), eq(Outcome.SENT));
    }

    @Test
    void telegramUploadsTheFileOfTheNearestEarlierStepWithoutItsJsonDescription() {
        anEarlierStepStored(PDF_OUTPUT);
        when(media.openDownloadable("media", "runs/r/a/report.pdf"))
                .thenReturn(new ByteArrayInputStream(new byte[] {1, 2, 3}));

        String output = run("telegram.deliver", "{\"file\":\"report.pdf\",\"bytes\":3}", "{\"attachFile\":true}");

        TelegramMessage message = sentToTelegram();
        assertThat(message.text()).isEmpty();
        assertThat(message.media().kind()).isEqualTo(TelegramMedia.Kind.DOCUMENT);
        assertThat(message.media().upload().fileName()).isEqualTo("report.pdf");
        assertThat(message.media().upload().bytes()).containsExactly(1, 2, 3);
        assertThat(output).contains("\"file\":\"report.pdf\"");
    }

    @Test
    void aMissingOrTooLargeFileFailsBeforeAnythingIsSent() {
        assertFails("telegram.deliver", "hi", "{\"attachFile\":true}", "delivery_no_file");
        anEarlierStepStored(PDF_OUTPUT.replace("\"bytes\":3", "\"bytes\":20971521"));
        assertFails("telegram.deliver", "hi", "{\"attachFile\":true}", "delivery_file_too_large");

        verify(telegram, never()).send(any(), any());
        verifyNoInteractions(ledger);
    }

    @Test
    void anOverlongTextIsShortenedAndTheOutputSaysSo() {
        assertThat(run("telegram.deliver", "x".repeat(5_000), null)).contains("\"shortened\":true");
        assertThat(sentToTelegram().text()).hasSize(4_096).endsWith("…");
    }

    @Test
    void aConfiguredMessageReplacesTheInput() {
        run("slack.deliver", "ignored", "{\"message\":\"Done & <ready>\"}");

        verify(slack).send(RUNNER, "Done & <ready>");
    }

    @Test
    void anUnclearAnswerIsRecordedAndNamed() {
        when(telegram.send(any(), any())).thenThrow(new ConnectorException(Reason.UPSTREAM_UNAVAILABLE, false,
                new LocalizedMessage("connector.upstreamUnavailable"), null, null));

        assertFails("telegram.deliver", "hi", null, "delivery_unclear");

        verify(ledger).finish(any(), eq(Outcome.UNCLEAR));
    }

    @Test
    void aClearRefusalIsRecordedAsNotSent() {
        doThrow(new ConnectorException(Reason.REFUSED, new LocalizedMessage("connector.slack.rejected")))
                .when(slack).send(any(), any());

        assertFails("slack.deliver", "hi", null, "connector_refused");

        verify(ledger).finish(any(), eq(Outcome.FAILED));
    }

    @Test
    void theLedgerDecidesWhetherARetrySends() {
        when(ledger.begin(any(), any(), any(), anyInt())).thenReturn(Permit.ALREADY_SENT, Permit.UNCLEAR,
                Permit.LIMIT_REACHED);

        assertThat(run("slack.deliver", "hi", null))
                .isEqualTo("{\"channel\":\"slack\",\"sent\":false,\"alreadySent\":true}");
        assertFails("slack.deliver", "hi", null, "delivery_unclear");
        assertFails("slack.deliver", "hi", null, "delivery_daily_limit");
        verify(slack, never()).send(any(), any());

        when(ledger.begin(any(), any(), any(), anyInt())).thenReturn(Permit.SEND_AGAIN);
        assertThat(run("slack.deliver", "hi", null)).contains("\"sent\":true").contains("\"mayRepeat\":true");
    }

    @Test
    void emailGoesToTheRunnersConfirmedAddressWithTheRunLinkAndOneLineSubject() {
        run("email.deliver", "Total: 5", "{\"subject\":\"Weekly\\r\\nBcc: x@example.com\"}");

        ArgumentCaptor<OutgoingMail> mail = ArgumentCaptor.captor();
        verify(mailer).send(mail.capture());
        assertThat(mail.getValue().key()).isEqualTo(MailKey.WORKFLOW_RESULT);
        assertThat(mail.getValue().memberId()).isEqualTo(RUNNER);
        assertThat(mail.getValue().to()).isEqualTo("runner@example.com");
        assertThat(mail.getValue().values()).startsWith("Weekly Bcc: x@example.com", "Total: 5");
        assertThat(mail.getValue().values().get(2).toString())
                .contains("https://app.example/workflows/" + WORKFLOW + "/runs/" + RUN);
        verify(ledger).begin(any(), eq(RUNNER), eq("email"), eq(20));
    }

    @Test
    void emailWithoutAConfirmedAddressSendsNothingAndAFailedMailIsUnclear() {
        when(mailer.send(any())).thenReturn(MailOutcome.FAILED);
        assertFails("email.deliver", "hi", null, "delivery_unclear");

        when(users.findConfirmedEmail(RUNNER)).thenReturn(Optional.empty());
        assertFails("email.deliver", "hi", null, "delivery_email_unverified");
        verify(mailer).send(any());
    }

    @Test
    void withoutAMailTransportTheEmailStepIsOffAndFailsClearlyWithoutUsingTheDailyLimit() {
        when(mailer.available()).thenReturn(false);
        when(mailer.send(any())).thenReturn(MailOutcome.FAILED);

        assertFails("email.deliver", "hi", null, "connector_turned_off");

        verifyNoInteractions(ledger);
        verify(mailer, never()).send(any());
        assertThat(delivery.executors()).filteredOn(StepExecutor::available).extracting(StepExecutor::type)
                .containsExactly("telegram.deliver", "slack.deliver");
    }

    @Test
    void noStepTakesARecipient() {
        assertFails("email.deliver", "hi", "{\"to\":\"x@example.com\"}", "step_config_invalid");
        assertFails("telegram.deliver", "hi", "{\"chatId\":5}", "step_config_invalid");
        assertFails("slack.deliver", "hi", "{\"webhookUrl\":\"https://x\"}", "step_config_invalid");
    }

    @Test
    void anEmptyTextIsNotSent() {
        assertFails("slack.deliver", "  ", null, "delivery_no_text");
        verifyNoInteractions(ledger);
    }

    @Test
    void aStepIsAvailableOnlyWhenItsFlagAndItsConnectorAreOn() {
        assertThat(delivery.executors()).allMatch(StepExecutor::available);

        when(telegram.available()).thenReturn(false);
        when(slack.available()).thenReturn(false);
        assertThat(delivery.executors().stream().filter(StepExecutor::available).map(StepExecutor::type))
                .containsExactly("email.deliver");

        when(telegram.available()).thenReturn(true);
        when(slack.available()).thenReturn(true);
        assertThat(delivery(new DeliveryProperties(false, false, false, 20)).executors())
                .noneMatch(StepExecutor::available);
    }

    /** A schedule is saved and resumed on this check alone. */
    @Test
    void theReadinessCheckOfAScheduleRefusesADeliveryThatIsSwitchedOffOrNotConnected() {
        List<WorkflowStep> send = List.of(new WorkflowStep(UUID.randomUUID(), WORKFLOW, (short) 1, "Send",
                "slack.deliver", null));
        doThrow(ConnectorException.of(Reason.NOT_CONNECTED)).when(slack).requireReady(RUNNER);
        RunStartGuards on = new RunStartGuards(List.of(new DeliveryReadinessGuard(delivery)));
        RunStartGuards off = new RunStartGuards(List.of(
                new DeliveryReadinessGuard(delivery(new DeliveryProperties(false, false, false, 20)))));

        assertThatThrownBy(() -> on.checkReadiness(RUNNER, WORKFLOW, send))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("DELIVERY_NOT_READY"));
        assertThatThrownBy(() -> off.checkReadiness(RUNNER, WORKFLOW, send))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    @Test
    void theGuardRefusesARunnerWithoutADestinationOfTheirOwn() {
        doThrow(ConnectorException.of(Reason.NOT_CONNECTED)).when(telegram).requireReady(RUNNER);
        DeliveryReadinessGuard guard = new DeliveryReadinessGuard(delivery);
        List<StepDef> defs = List.of(new StepDef(1, "Say", "echo", null, null),
                new StepDef(2, "Send", "telegram.deliver", null, null));

        assertThatThrownBy(() -> guard.check(RUNNER, WORKFLOW, defs, new StartContext(true)))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("DELIVERY_NOT_READY"));

        guard.check(RUNNER, WORKFLOW, List.of(defs.getFirst(), new StepDef(2, "Send", "slack.deliver", null, null)),
                new StartContext(true));
    }
}
