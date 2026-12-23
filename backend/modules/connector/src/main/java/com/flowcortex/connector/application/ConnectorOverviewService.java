package com.flowcortex.connector.application;

import com.flowcortex.connector.api.ConnectorCredentials;
import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.application.ConnectorAccess.Granted;
import com.flowcortex.connector.application.ConnectorDirectory.Entry;
import com.flowcortex.connector.application.ConnectorListing.Item;
import com.flowcortex.connector.application.google.GoogleProperties;
import com.flowcortex.connector.application.slack.SlackProperties;
import com.flowcortex.connector.application.telegram.TelegramProperties;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * What a member sees of the connectors across providers: the catalogue, their own connections and the usage
 * switch. Every read is scoped to the member in the store; no result carries a token.
 */
@Service
public class ConnectorOverviewService {

    private final ConnectorAccess access;
    private final ConnectorCredentials credentials;
    private final GoogleProperties google;
    private final TelegramProperties telegram;
    private final SlackProperties slack;

    ConnectorOverviewService(ConnectorAccess access, ConnectorCredentials credentials, GoogleProperties google,
            TelegramProperties telegram, SlackProperties slack) {
        this.access = access;
        this.credentials = credentials;
        this.google = google;
        this.telegram = telegram;
        this.slack = slack;
    }

    public List<Entry> directory() {
        return ConnectorDirectory.entries(google.enabled(), telegram.enabled(), slack.enabled());
    }

    /**
     * Every connection of the member, active or not, in the store's order. It applies no provider switch: it calls no
     * third party, and a member must still see a connection of a provider that was switched off in order to remove it.
     */
    public List<Item> list(UUID memberId) {
        return credentials.list(memberId, true).stream()
                .map(ConnectorListing::item)
                .flatMap(Optional::stream)
                .toList();
    }

    /**
     * Sets, never toggles, the usage switch of the member's active connection. Refuses in the connector gate's
     * order and writes nothing for a refusal; a row of a kind the listing cannot classify is refused as not connected
     * so a provider with a switch of its own cannot be flipped past it.
     */
    public Item setUsage(UUID memberId, String provider, boolean enabled) {
        boolean switchOn = ConnectorDirectory.switchOn(provider, google.enabled(), telegram.enabled(),
                slack.enabled());
        access.requireMember(memberId, switchOn);
        if (!ConnectorCredentials.PROVIDER_PATTERN.matcher(provider).matches()) {
            throw ConnectorException.of(Reason.NOT_CONNECTED);
        }
        Granted granted = access.manage(memberId, provider, switchOn, false);
        if (ConnectorListing.item(granted.connection()).isEmpty()) {
            throw ConnectorException.of(Reason.NOT_CONNECTED);
        }
        if (!credentials.setUsageEnabled(memberId, provider, enabled)) {
            throw ConnectorException.of(Reason.NOT_CONNECTED);
        }
        return credentials.find(memberId, provider)
                .flatMap(ConnectorListing::item)
                .orElseThrow(() -> ConnectorException.of(Reason.NOT_CONNECTED));
    }
}
