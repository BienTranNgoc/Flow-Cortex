package com.flowcortex.connector.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.connector.api.ConnectorConnection;
import com.flowcortex.connector.application.ConnectorListing.Item;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ConnectorListingTest {

    private static final Instant CREATED = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant UPDATED = Instant.parse("2026-11-02T00:00:00Z");

    private static ConnectorConnection row(String provider, boolean active, boolean usageEnabled,
            Map<String, Object> metadata) {
        return new ConnectorConnection(provider, List.of("scope-a"), metadata, null, active, usageEnabled, null,
                CREATED, UPDATED);
    }

    @Test
    void anActiveGoogleRowIsConnectedWithItsEmail() {
        Item item = ConnectorListing.item(row("google", true, true, Map.of("email", "ana@example.com"))).orElseThrow();

        assertThat(item.provider()).isEqualTo("google");
        assertThat(item.kind()).isEqualTo("google");
        assertThat(item.state()).isEqualTo("connected");
        assertThat(item.account()).isEqualTo("ana@example.com");
        assertThat(item.usageEnabled()).isTrue();
        assertThat(item.createdAt()).isEqualTo(CREATED);
        assertThat(item.updatedAt()).isEqualTo(UPDATED);
    }

    @Test
    void anInactiveGoogleRowNeedsReconnectAndKeepsItsAccount() {
        Item item = ConnectorListing.item(row("google", false, true, Map.of("email", "ana@example.com"))).orElseThrow();

        assertThat(item.state()).isEqualTo("needs_reconnect");
        assertThat(item.account()).isEqualTo("ana@example.com");
    }

    @Test
    void aTelegramRowShowsItsBotAndItsUsageSwitch() {
        Item item = ConnectorListing.item(row("telegram", true, false, Map.of("botUsername", "nodi_bot")))
                .orElseThrow();

        assertThat(item.kind()).isEqualTo("telegram");
        assertThat(item.account()).isEqualTo("nodi_bot");
        assertThat(item.usageEnabled()).isFalse();
    }

    @Test
    void aCustomApiRowIsKindHttpWithItsLabelAsAccount() {
        Map<String, Object> metadata = Map.of("kind", "http", "label", "Notion", "baseUrl", "https://api.notion.com",
                "extraHeaderNames", List.of("X-Team"));

        Item item = ConnectorListing.item(row("notion-main", true, true, metadata)).orElseThrow();

        assertThat(item.provider()).isEqualTo("notion-main");
        assertThat(item.kind()).isEqualTo("http");
        assertThat(item.account()).isEqualTo("Notion");
    }

    @Test
    void theItemHasNoFieldThatCouldHoldASecretOrMetadata() {
        assertThat(Arrays.stream(Item.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("provider", "kind", "state", "account", "usageEnabled", "createdAt", "updatedAt");
    }

    @Test
    void aGoogleRowWithoutAnEmailHasNoAccount() {
        Item item = ConnectorListing.item(row("google", true, true, Map.of())).orElseThrow();

        assertThat(item.account()).isNull();
    }

    @Test
    void aRowWithoutMetadataStillClassifiesByProvider() {
        Map<String, Object> noMetadata = null;

        Optional<Item> item = ConnectorListing.item(row("telegram", true, true, noMetadata));

        assertThat(item).isPresent();
        assertThat(item.orElseThrow().account()).isNull();
    }

    @Test
    void aNonTextAccountIsNotShown() {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("email", 42);

        assertThat(ConnectorListing.item(row("google", true, true, metadata)).orElseThrow().account()).isNull();
    }

    @Test
    void aSlackRowShowsTheNameTheMemberGaveIt() {
        assertThat(ConnectorListing.item(row("slack", true, true, Map.of("label", "#ops"))).orElseThrow().account())
                .isEqualTo("#ops");
    }

    @Test
    void aRowOfAnUnknownProviderWithoutAKindIsLeftOut() {
        assertThat(ConnectorListing.item(row("discord", true, true, Map.of("team", "T1")))).isEmpty();
    }

    @Test
    void aCustomApiRowWithAnotherKindIsLeftOut() {
        assertThat(ConnectorListing.item(row("notion-main", true, true, Map.of("kind", "other", "label", "X"))))
                .isEmpty();
    }
}
