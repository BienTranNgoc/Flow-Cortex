package com.flowcortex.connector.application.slack;

import com.flowcortex.connector.api.ConnectorException;
import com.flowcortex.connector.api.ConnectorException.Reason;
import com.flowcortex.connector.api.SlackConnector;
import com.flowcortex.shared.web.LocalizedMessage;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/** The pure rules of the Slack connector: no I/O, every decision a function of its input. */
final class SlackRules {

    static final int MAX_LABEL = 80;

    /** The whole address is matched, so the host, the scheme and the port cannot be anything else. */
    private static final Pattern WEBHOOK =
            Pattern.compile("https://hooks\\.slack\\.com/services/[A-Za-z0-9]{1,40}/[A-Za-z0-9]{1,40}/[A-Za-z0-9]{1,80}");
    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(1);

    private SlackRules() {
    }

    /** The address of an incoming webhook, or empty for anything else. */
    static Optional<URI> webhook(String raw) {
        String address = raw == null ? "" : raw.trim();
        return WEBHOOK.matcher(address).matches() ? Optional.of(URI.create(address)) : Optional.empty();
    }

    /** The member's name for the connection on one line; {@code Slack} when blank. */
    static String label(String raw) {
        String label = raw == null ? "" : raw.replaceAll("\\p{Cntrl}+", " ").strip();
        if (label.isEmpty()) {
            return "Slack";
        }
        return label.codePointCount(0, label.length()) <= MAX_LABEL ? label
                : label.substring(0, label.offsetByCodePoints(0, MAX_LABEL));
    }

    static void checkText(String text) {
        if (text == null || text.isBlank() || text.length() > SlackConnector.MAX_TEXT) {
            throw new ConnectorException(Reason.INVALID_INPUT,
                    new LocalizedMessage("connector.slack.textInvalid", SlackConnector.MAX_TEXT));
        }
    }

    /** Escapes the three characters that open a mention, a link or an entity in Slack's text. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The failure of a status outside 2xx; Slack's own words are never repeated. */
    static ConnectorException refusal(int status, Duration retryAfter) {
        if (status == 429) {
            Duration wait = retryAfter == null || retryAfter.isZero() ? DEFAULT_RETRY_AFTER : retryAfter;
            return new ConnectorException(Reason.RATE_LIMITED, true,
                    new LocalizedMessage("connector.slack.rateLimited", wait.toSeconds()), "rateLimited", wait);
        }
        if (status >= 500) {
            // The request reached Slack, so the message may have been posted and a retry could duplicate it.
            return new ConnectorException(Reason.UPSTREAM_UNAVAILABLE, false,
                    new LocalizedMessage("connector.upstreamUnavailable"), null, null);
        }
        if (status == 403 || status == 404 || status == 410) {
            return new ConnectorException(Reason.REFUSED, false, new LocalizedMessage("connector.slack.webhookGone"),
                    "webhookGone", null);
        }
        return new ConnectorException(Reason.REFUSED, false, new LocalizedMessage("connector.slack.rejected"),
                "rejected", null);
    }
}
