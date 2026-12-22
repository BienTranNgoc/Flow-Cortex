package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CatalogSnapshotTest {

    private static ModelRow row(String capability, String modelKey) {
        return new ModelRow(capability, modelKey, "gemini", "text", true, false, null);
    }

    @Test
    void anUnprimedSnapshotHasNoCapability() {
        CatalogSnapshot snapshot = CatalogSnapshot.unprimed();

        assertThat(snapshot.primed()).isFalse();
        assertThat(snapshot.capabilityOn()).isEmpty();
        assertThat(snapshot.rows("translate")).isEmpty();
    }

    @Test
    void aSnapshotBuiltFromRowsIsPrimedAndItsCollectionsRejectWrites() {
        CatalogSnapshot snapshot = CatalogSnapshot.of(Map.of("translate", true), List.of(row("translate", "a")));

        assertThat(snapshot.primed()).isTrue();
        assertThatThrownBy(() -> snapshot.capabilityOn().put("x", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.rowsByCapability().put("x", List.of()))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snapshot.rows("translate").add(row("translate", "b")))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void theSourceMapIsCopiedSoALaterChangeToItDoesNotReachTheSnapshot() {
        Map<String, Boolean> source = new java.util.HashMap<>(Map.of("translate", true));

        CatalogSnapshot snapshot = CatalogSnapshot.of(source, List.of());
        source.put("translate", false);

        assertThat(snapshot.capabilityOn()).containsEntry("translate", true);
    }

    @Test
    void rowsOfACapabilityComeBackOrderedByModelKey() {
        CatalogSnapshot snapshot = CatalogSnapshot.of(Map.of("translate", true, "summarize", true),
                List.of(row("translate", "gemini-3.8-flash"), row("summarize", "z"),
                        row("translate", "gemini-3.5-flash-lite")));

        assertThat(snapshot.rows("translate")).extracting(ModelRow::modelKey)
                .containsExactly("gemini-3.5-flash-lite", "gemini-3.8-flash");
        assertThat(snapshot.rows("summarize")).extracting(ModelRow::modelKey).containsExactly("z");
        assertThat(snapshot.rows("echo")).isEmpty();
    }
}
