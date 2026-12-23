package com.flowcortex.workflow.application;

import com.flowcortex.mail.api.MailKey;
import com.flowcortex.mail.api.MailOutcome;
import com.flowcortex.mail.api.Mailer;
import com.flowcortex.mail.api.OutgoingMail;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.application.DeliveryText.Fitted;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Mails the text to the confirmed address of the run's owner, with a link to the run. */
@Component
class EmailDeliveryChannel implements DeliveryChannel {

    static final String UNVERIFIED = "delivery_email_unverified";
    static final int MAX_TEXT = 20_000;
    static final int MAX_SUBJECT = 150;

    /** A run has no request to read a language from, so its mail is in the product's own, as the trash digest is. */
    private static final Locale VIETNAMESE = Locale.of("vi");

    private final UserDirectory users;
    private final Mailer mailer;
    private final DeliveryProperties properties;
    private final String publicUrl;

    EmailDeliveryChannel(UserDirectory users, Mailer mailer, DeliveryProperties properties,
            @Value("${flowcortex.app.public-url:}") String publicUrl) {
        this.users = users;
        this.mailer = mailer;
        this.properties = properties;
        this.publicUrl = publicUrl.strip().replaceAll("/+$", "");
    }

    @Override
    public String name() {
        return "email";
    }

    /** Without a mail transport nothing can leave, so the step is off rather than unclear about every message. */
    @Override
    public boolean enabled() {
        return properties.emailEnabled() && mailer.available();
    }

    @Override
    public int dailyLimit() {
        return properties.emailDailyLimit();
    }

    @Override
    public void requireReady(UUID ownerId) {
        address(ownerId);
    }

    private String address(UUID ownerId) {
        return users.findConfirmedEmail(ownerId).orElseThrow(() -> new StepFailedException(UNVERIFIED,
                "The account has no confirmed email address."));
    }

    /** The mailer escapes the values for its HTML part. Its FAILED may follow a handover to the relay, so it is unclear. */
    @Override
    public boolean send(Message message) {
        Fitted text = DeliveryText.fit(message.text(), MAX_TEXT, UnaryOperator.identity());
        MailOutcome outcome = mailer.send(new OutgoingMail(MailKey.WORKFLOW_RESULT, message.ownerId(),
                address(message.ownerId()), VIETNAMESE,
                List.of(subject(message.subject()), text.text(), link(message))));
        return switch (outcome) {
            case SENT -> text.shortened();
            case SUPPRESSED -> throw new StepFailedException(UNVERIFIED, "The account takes no mail.");
            case FAILED -> throw new UnclearException(null);
        };
    }

    private static Object subject(String subject) {
        String line = subject == null ? "" : subject.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
        return line.isEmpty() ? new LocalizedMessage("email.workflowResult.defaultSubject")
                : DeliveryText.fit(line, MAX_SUBJECT, UnaryOperator.identity()).text();
    }

    private Object link(Message message) {
        return publicUrl.isEmpty() ? "" : new LocalizedMessage("email.workflowResult.link",
                publicUrl + "/workflows/" + message.workflowId() + "/runs/" + message.runId());
    }
}
