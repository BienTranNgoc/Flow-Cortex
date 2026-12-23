package com.flowcortex.workflow.application;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.SlackConnector;
import com.flowcortex.workflow.application.DeliveryText.Fitted;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Component;

/** Delivers text to the channel of the incoming webhook the run's owner saved; a webhook cannot carry a file. */
@Component
class SlackDeliveryChannel implements DeliveryChannel {

    private static final String CONNECTOR = "Slack";

    private final SlackConnector slack;
    private final DeliveryProperties properties;

    SlackDeliveryChannel(SlackConnector slack, DeliveryProperties properties) {
        this.slack = slack;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "slack";
    }

    @Override
    public boolean enabled() {
        return properties.slackEnabled() && slack.available();
    }

    @Override
    public int dailyLimit() {
        return 0;
    }

    @Override
    public void requireReady(UUID ownerId) {
        try {
            slack.requireReady(ownerId);
        } catch (ConnectorException e) {
            throw ConnectorCallFailures.of(e, CONNECTOR);
        }
    }

    /** The connector escapes the text itself, so it is only cut here. */
    @Override
    public boolean send(Message message) {
        Fitted text = DeliveryText.fit(message.text(), SlackConnector.MAX_TEXT, UnaryOperator.identity());
        try {
            slack.send(message.ownerId(), text.text());
        } catch (ConnectorException e) {
            throw TelegramDeliveryChannel.failure(e, CONNECTOR);
        }
        return text.shortened();
    }
}
