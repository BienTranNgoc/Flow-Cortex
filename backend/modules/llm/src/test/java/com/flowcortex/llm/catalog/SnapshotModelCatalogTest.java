package com.flowcortex.llm.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ModelResolution.Code;
import com.flowcortex.llm.api.ModelResolution.Refused;
import com.flowcortex.llm.api.ModelResolution.Resolved;
import com.flowcortex.llm.api.ModelResolveRequest;
import com.flowcortex.llm.catalog.AdapterReadinessTest.FakeProvider;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SnapshotModelCatalogTest {

    private final CatalogSnapshotHolder holder = new CatalogSnapshotHolder();
    private final FakeProvider fal = new FakeProvider("fal", ProviderCategory.IMAGE, false, Set.of("nano-banana"));
    private final ProviderRegistry providers = mock(ProviderRegistry.class);
    private final SnapshotModelCatalog catalog = new SnapshotModelCatalog(holder, providers);

    SnapshotModelCatalogTest() {
        when(providers.find("fal")).thenReturn(Optional.of(fal));
    }

    private void prime(Map<String, Boolean> capabilities, ModelRow... rows) {
        holder.publish(CatalogSnapshot.of(capabilities, List.of(rows)));
    }

    @Test
    void aSwitchedOffCapabilityReadsOffAndNoRepositoryIsTouched() {
        CatalogCapabilityRepository capabilityRepository = mock(CatalogCapabilityRepository.class);
        CatalogModelRepository modelRepository = mock(CatalogModelRepository.class);
        prime(Map.of("generate_video", false));

        assertThat(catalog.capabilityState("generate_video")).isEqualTo(CapabilityState.OFF);
        catalog.resolve("generate_video", null);

        verifyNoInteractions(capabilityRepository, modelRepository);
    }

    @Test
    void aSwitchedOnCapabilityReadsOn() {
        prime(Map.of("translate", true));

        assertThat(catalog.capabilityState("translate")).isEqualTo(CapabilityState.ON);
    }

    @Test
    void beforeTheFirstLoadTheStateIsUnprimed() {
        assertThat(catalog.capabilityState("translate")).isEqualTo(CapabilityState.UNPRIMED);
    }

    @Test
    void anUncataloguedTypeReadsUnknown() {
        prime(Map.of("translate", true));

        assertThat(catalog.capabilityState("image.gen")).isEqualTo(CapabilityState.UNKNOWN);
    }

    @Test
    void resolvingBeforeTheFirstLoadIsRefusedCatalogUnavailable() {
        assertThat(catalog.resolve("translate", null)).isEqualTo(
                new Refused(Code.CATALOG_UNAVAILABLE, "translate", List.of()));
    }

    @Test
    void aProviderConfiguredAfterTheSnapshotLoadedTurnsTheSameRowRunnableWithNoReload() {
        prime(Map.of("generate_keyframe", true),
                new ModelRow("generate_keyframe", "nano-banana", "fal", "image", true, false, null));

        assertThat(catalog.resolve("generate_keyframe", null)).isInstanceOf(Refused.class);

        fal.configure(true);

        assertThat(catalog.resolve("generate_keyframe", null))
                .isEqualTo(new Resolved("generate_keyframe", "nano-banana", "fal", "image"));
    }

    @Test
    void resolveRequestHonoursTierPinAndLiveProviderReadiness() {
        FakeProvider gemini = new FakeProvider("gemini", ProviderCategory.TEXT, true,
                Set.of("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.5-pro"));
        when(providers.find("gemini")).thenReturn(Optional.of(gemini));
        prime(Map.of("llm.text", true),
                new ModelRow("llm.text", "gemini-2.5-flash-lite", "gemini", "text", true, false, "cheap"),
                new ModelRow("llm.text", "gemini-2.5-flash", "gemini", "text", true, false, "standard"),
                new ModelRow("llm.text", "gemini-2.5-pro", "gemini", "text", true, false, "premium"));

        assertThat(catalog.resolve(new ModelResolveRequest("llm.text", null, "cheap", null, true)))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash-lite", "gemini", "text"));
        assertThat(catalog.resolve(new ModelResolveRequest("llm.text", null, null, "gemini-2.5-flash", true)))
                .isEqualTo(new Resolved("llm.text", "gemini-2.5-flash", "gemini", "text"));
        assertThat(catalog.resolve("llm.text", null))
                .isEqualTo(new Refused(Code.AMBIGUOUS, "llm.text",
                        List.of("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.5-pro")));
    }
}
