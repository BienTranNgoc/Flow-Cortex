package com.flowcortex.settings.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.settings.api.SettingDefinition;
import com.flowcortex.settings.api.SettingKey;
import com.flowcortex.settings.api.SettingScope;
import com.flowcortex.settings.infrastructure.SettingStore;
import com.flowcortex.settings.infrastructure.SettingStore.StoredChange;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.node.JsonNodeFactory;

class SettingsServiceBranchesTest {

    private enum Mode {
        FAST, SAFE
    }

    private SettingStore store;
    private SettingsService service;

    @BeforeEach
    void setUp() {
        store = mock(SettingStore.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(mock(TransactionStatus.class));

        List<SettingDefinition<?>> defs = List.of(
                SettingDefinition.switchKey("gen.feature.flag", false, () -> false),
                SettingDefinition.integerKey("gen.feature.limit", 1, 10, () -> 5),
                SettingDefinition.enumKey("gen.feature.mode", List.of("FAST", "SAFE"), "FAST", () -> "FAST"));
        SettingsRegistry registry = new SettingsRegistry(defs);
        service = new SettingsService(store, registry, tx, new SimpleMeterRegistry());
    }

    @Test
    void describeAndDeclaredKeysRespectScope() {
        assertThat(service.declaredKeys(SettingScope.GENERAL))
                .containsExactlyInAnyOrder("gen.feature.flag", "gen.feature.limit", "gen.feature.mode");
        assertThat(service.declaredKeys(SettingScope.PAYMENT_OPS)).isEmpty();
        assertThat(service.describe(SettingScope.GENERAL)).hasSize(3);
        assertThat(service.describe("gen.feature.flag", SettingScope.GENERAL)).isPresent();
        assertThat(service.describe("gen.feature.flag", SettingScope.PAYMENT_OPS)).isEmpty();
        assertThat(service.describe("missing", SettingScope.GENERAL)).isEmpty();
    }

    @Test
    void writeValidatesReasonAndRefusesInvalidValuesByType() {
        UUID actor = UUID.randomUUID();
        when(store.find(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.write("gen.feature.flag", SettingScope.GENERAL,
                JsonNodeFactory.instance.booleanNode(true), actor, "x".repeat(2001)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.write("gen.feature.flag", SettingScope.GENERAL,
                JsonNodeFactory.instance.stringNode("bad"), actor, "  "))
                .isInstanceOf(UnprocessableEntityException.class);

        assertThatThrownBy(() -> service.write("gen.feature.limit", SettingScope.GENERAL,
                JsonNodeFactory.instance.numberNode(999), actor, "too high"))
                .isInstanceOf(UnprocessableEntityException.class);

        assertThatThrownBy(() -> service.write("gen.feature.mode", SettingScope.GENERAL,
                JsonNodeFactory.instance.stringNode("UNKNOWN"), actor, null))
                .isInstanceOf(UnprocessableEntityException.class);

        var desc = service.write("gen.feature.flag", SettingScope.GENERAL,
                JsonNodeFactory.instance.booleanNode(true), actor, "  valid reason  ");
        assertThat(desc.name()).isEqualTo("gen.feature.flag");
    }

    @Test
    void scopedHistoryHandlesNamedAllAndEmptyScopes() {
        UUID id = UUID.randomUUID();
        UUID actor = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        when(store.historyForKeys(org.mockito.ArgumentMatchers.anyCollection(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of(new StoredChange(id, "gen.feature.flag", "false", "true", actor, "r", now)));
        when(store.countHistoryForKeys(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(1L);

        assertThat(service.history(SettingScope.GENERAL, Optional.of("gen.feature.flag"), 0, 10).items()).hasSize(1);
        assertThat(service.history(SettingScope.GENERAL, Optional.empty(), 0, 10).total()).isEqualTo(1L);
        assertThat(service.history(SettingScope.PAYMENT_OPS, Optional.empty(), 0, 10).items()).isEmpty();
        assertThatThrownBy(() -> service.history(SettingScope.PAYMENT_OPS, Optional.of("gen.feature.flag"), 0, 10))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void lastChangeDegradesGracefullyAndDefinitionOfRejectsUnknownOrMismatchedKey() {
        when(store.find("gen.feature.flag")).thenThrow(new DataRetrievalFailureException("db error"));
        assertThat(service.lastChange(SettingKey.switchKey("gen.feature.flag"))).isEmpty();

        assertThatThrownBy(() -> service.get(SettingKey.switchKey("undeclared.feature.key")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(SettingKey.integerKey("gen.feature.flag")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
