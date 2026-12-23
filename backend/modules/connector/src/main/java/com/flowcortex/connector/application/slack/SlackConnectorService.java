package com.flowcortex.connector.application.slack;

import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.ConnectorTokens;
import com.flowcortex.connector.api.SlackConnector;
import com.flowcortex.connector.application.ConnectorAccess;
import com.flowcortex.connector.application.ConnectorAccess.Granted;
import com.flowcortex.connector.application.slack.SlackWebhookApi.Reply;
import com.flowcortex.shared.web.LocalizedMessage;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The Slack connector: saves a member's incoming webhook and posts to it. The webhook address is the credential: it is
 * stored encrypted like a bot token, read only through {@link ConnectorAccess}, and never returned or logged.
 */
@Service
public class SlackConnectorService implements SlackConnector {

    static final String PROVIDER = "slack";

    /** What a member may see of the connection; the address is not part of it. */
    public record SlackConnection(String provider, String label, boolean usageEnabled) {
    }

    private final ConnectorAccess access;
    private final ConnectorCredentials credentials;
    private final SlackWebhookApi api;
    private final SlackProperties properties;

    SlackConnectorService(ConnectorAccess access, ConnectorCredentials credentials, SlackWebhookApi api,
            SlackProperties properties) {
        this.access = access;
        this.credentials = credentials;
        this.api = api;
        this.properties = properties;
    }

    /** Stores the webhook, replacing any earlier one. Slack offers no check that posts nothing, so none is made. */
    public SlackConnection connect(UUID memberId, String webhookUrl, String label) {
        access.requireMember(memberId, properties.enabled());
        URI webhook = SlackRules.webhook(webhookUrl).orElseThrow(() -> new ConnectorException(Reason.INVALID_INPUT,
                new LocalizedMessage("connector.slack.webhookInvalid")));
        String name = SlackRules.label(label);
        credentials.connect(memberId, PROVIDER, new ConnectorTokens(webhook.toString(), null, null, List.of()),
                Map.of("label", name));
        return new SlackConnection(PROVIDER, name, true);
    }

    @Override
    public boolean available() {
        return properties.enabled();
    }

    @Override
    public void requireReady(UUID memberId) {
        webhook(memberId);
    }

    @Override
    public void send(UUID memberId, String text) {
        URI webhook = webhook(memberId);
        SlackRules.checkText(text);
        Reply reply = api.post(webhook, Map.of("text", SlackRules.escape(text), "mrkdwn", false,
                "unfurl_links", false, "unfurl_media", false));
        if (reply.status() < 200 || reply.status() >= 300) {
            throw SlackRules.refusal(reply.status(), reply.retryAfter());
        }
    }

    /** The stored address, judged again: only Slack's own host is ever called. */
    private URI webhook(UUID memberId) {
        Granted granted = access.use(memberId, PROVIDER, properties.enabled());
        return SlackRules.webhook(granted.tokens().accessToken())
                .orElseThrow(() -> ConnectorException.of(Reason.CREDENTIAL_UNREADABLE));
    }
}
