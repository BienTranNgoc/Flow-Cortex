package com.flowcortex.workflow.application;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.TelegramConnector;
import com.flowcortex.connector.api.TelegramMedia;
import com.flowcortex.connector.api.TelegramMessage;
import com.flowcortex.workflow.application.DeliveryText.Fitted;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Delivers to the default chat of the bot the run's owner connected. */
@Component
class TelegramDeliveryChannel implements DeliveryChannel {

    static final String NO_CHAT = "delivery_no_chat";
    static final int MAX_TEXT = 4_096;
    static final int MAX_CAPTION = 1_024;
    /** Telegram takes a larger picture only as a document. */
    static final int MAX_PHOTO_BYTES = 10 * 1024 * 1024;

    private static final String CONNECTOR = "Telegram";

    private final TelegramConnector telegram;
    private final DeliveryProperties properties;

    TelegramDeliveryChannel(TelegramConnector telegram, DeliveryProperties properties) {
        this.telegram = telegram;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "telegram";
    }

    @Override
    public boolean enabled() {
        return properties.telegramEnabled() && telegram.available();
    }

    @Override
    public int dailyLimit() {
        return 0;
    }

    @Override
    public void requireReady(UUID ownerId) {
        try {
            telegram.requireReady(ownerId);
        } catch (ConnectorException e) {
            throw e.reason() == Reason.INVALID_INPUT
                    ? new StepFailedException(NO_CHAT, "The Telegram connection has no default chat.", e)
                    : ConnectorCallFailures.of(e, CONNECTOR);
        }
    }

    @Override
    public boolean send(Message message) {
        Attachment file = message.file();
        Fitted text = DeliveryText.fit(message.text(), file == null ? MAX_TEXT : MAX_CAPTION,
                DeliveryText::escapeHtml);
        TelegramMedia media = file == null ? null
                : TelegramMedia.ofUpload(kind(file), file.fileName(), file.mime(), file.bytes());
        try {
            telegram.send(message.ownerId(),
                    new TelegramMessage(null, text.text(), media, TelegramMessage.ParseMode.HTML));
        } catch (ConnectorException e) {
            throw failure(e, CONNECTOR);
        }
        return text.shortened();
    }

    /** A failure that leaves open whether the service posted the message, or the step failure of any other. */
    static RuntimeException failure(ConnectorException e, String connector) {
        return e.reason() == Reason.UPSTREAM_UNAVAILABLE && !e.retryable()
                ? new UnclearException(e) : ConnectorCallFailures.of(e, connector);
    }

    private static TelegramMedia.Kind kind(Attachment file) {
        if ((file.mime().startsWith("image/png") || file.mime().startsWith("image/jpeg"))
                && file.bytes().length <= MAX_PHOTO_BYTES) {
            return TelegramMedia.Kind.PHOTO;
        }
        return file.mime().startsWith("video/mp4") ? TelegramMedia.Kind.VIDEO : TelegramMedia.Kind.DOCUMENT;
    }
}
