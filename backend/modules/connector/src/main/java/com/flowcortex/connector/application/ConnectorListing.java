package com.flowcortex.connector.application;

import com.flowcortex.connector.api.ConnectorConnection;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * Projects a stored connection to what a member's own page may show. The item names its fields one by one, so a
 * key added to the stored metadata later never reaches a response by default.
 */
public final class ConnectorListing {

    static final String CONNECTED = "connected";
    static final String NEEDS_RECONNECT = "needs_reconnect";

    private static final String METADATA_KIND = "kind";

    /** {@code state} is {@code connected} or {@code needs_reconnect}; {@code account} is null when not recorded. */
    @Schema(name = "ConnectorListItem")
    public record Item(String provider, String kind, String state, String account, boolean usageEnabled,
            Instant createdAt, Instant updatedAt) {
    }

    private ConnectorListing() {
    }

    /** Empty when the row's kind cannot be told: neither Google, Telegram, Slack nor a Custom API connection. */
    public static Optional<Item> item(ConnectorConnection connection) {
        Map<String, Object> metadata = connection.metadata() == null ? Map.of() : connection.metadata();
        return switch (connection.provider()) {
            case ConnectorDirectory.GOOGLE -> Optional.of(item(connection, ConnectorDirectory.GOOGLE, text(metadata, "email")));
            case ConnectorDirectory.TELEGRAM ->
                    Optional.of(item(connection, ConnectorDirectory.TELEGRAM, text(metadata, "botUsername")));
            case ConnectorDirectory.SLACK ->
                    Optional.of(item(connection, ConnectorDirectory.SLACK, text(metadata, "label")));
            default -> ConnectorDirectory.HTTP.equals(metadata.get(METADATA_KIND))
                    ? Optional.of(item(connection, ConnectorDirectory.HTTP, text(metadata, "label")))
                    : Optional.empty();
        };
    }

    private static Item item(ConnectorConnection connection, String kind, String account) {
        return new Item(connection.provider(), kind, connection.active() ? CONNECTED : NEEDS_RECONNECT, account,
                connection.usageEnabled(), connection.createdAt(), connection.updatedAt());
    }

    private static String text(Map<String, Object> metadata, String key) {
        return metadata.get(key) instanceof String value && !value.isBlank() ? value : null;
    }
}
