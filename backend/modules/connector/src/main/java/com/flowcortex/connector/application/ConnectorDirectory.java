package com.flowcortex.connector.application;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The connectors Nodi offers, in the order a member sees them, and whether each can be connected now. The
 * catalogue is code: a provider becomes connectable with code, so a table would only restate it.
 */
public final class ConnectorDirectory {

    static final String GOOGLE = "google";
    static final String TELEGRAM = "telegram";
    static final String SLACK = "slack";
    static final String HTTP = "http";

    static final String AVAILABLE = "available";
    static final String TURNED_OFF = "turned_off";
    static final String COMING_SOON = "coming_soon";

    /** {@code auth} is null for a connector that is only announced. */
    @Schema(name = "ConnectorDirectoryEntry")
    public record Entry(String key, String label, String auth, String state) {
    }

    private ConnectorDirectory() {
    }

    /** The entries; Google, Telegram and Slack are {@code turned_off} while their server switch is off. */
    public static List<Entry> entries(boolean googleOn, boolean telegramOn, boolean slackOn) {
        return List.of(
                new Entry(GOOGLE, "Google", "oauth2", googleOn ? AVAILABLE : TURNED_OFF),
                new Entry(TELEGRAM, "Telegram", "bot_token", telegramOn ? AVAILABLE : TURNED_OFF),
                new Entry(SLACK, "Slack", "webhook", slackOn ? AVAILABLE : TURNED_OFF),
                new Entry(HTTP, "Custom API", "api_key", AVAILABLE),
                comingSoon("gmail", "Gmail"),
                comingSoon("zalo", "Zalo"),
                comingSoon("facebook", "Facebook"),
                comingSoon("tiktok", "TikTok"),
                comingSoon("youtube", "YouTube"));
    }

    /**
     * The server switch that guards a connection row of {@code provider}; a Custom API key has none. Only a row the
     * listing classifies as {@code http} may reach the {@code true} branch.
     */
    public static boolean switchOn(String provider, boolean googleOn, boolean telegramOn, boolean slackOn) {
        return switch (provider) {
            case GOOGLE -> googleOn;
            case TELEGRAM -> telegramOn;
            case SLACK -> slackOn;
            default -> true;
        };
    }

    private static Entry comingSoon(String key, String label) {
        return new Entry(key, label, null, COMING_SOON);
    }
}
