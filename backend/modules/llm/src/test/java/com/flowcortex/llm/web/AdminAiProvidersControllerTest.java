package com.flowcortex.llm.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.registry.ModelActivity;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.registry.ProviderOverview;
import com.flowcortex.llm.registry.ProviderRegistry;
import com.flowcortex.llm.registry.RegisteredProvider;
import com.flowcortex.llm.registry.RegisteredProvider.ConfigStatus;
import com.flowcortex.llm.registry.RegisteredProvider.ProviderCategory;
import com.flowcortex.llm.registry.RegisteredProvider.SlotView;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModel;
import com.flowcortex.llm.registry.RegisteredProvider.VendorModels;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class AdminAiProvidersControllerTest {

    private final ProviderRegistry registry = mock(ProviderRegistry.class);
    private final ModelActivity activity = mock(ModelActivity.class);
    private final AdminAiProvidersController controller = new AdminAiProvidersController(registry, activity);

    private static RegisteredProvider provider(String key, boolean configured, List<String> missing,
            boolean liveCheckable, ProbeResult liveCheckResult) {
        RegisteredProvider provider = mock(RegisteredProvider.class);
        when(provider.key()).thenReturn(key);
        when(provider.category()).thenReturn(ProviderCategory.TEXT);
        when(provider.configStatus()).thenReturn(new ConfigStatus(configured, missing));
        when(provider.liveCheckable()).thenReturn(liveCheckable);
        when(provider.liveCheck()).thenReturn(liveCheckResult);
        when(provider.slots()).thenReturn(List.of(new SlotView("fast", List.of("gemini-2.5-flash"))));
        when(provider.acceptsModelKey("gemini-2.5-flash")).thenReturn(true);
        return provider;
    }

    @Test
    void overviewAssemblesProvidersAndSlotActivity() {
        RegisteredProvider gemini = provider("gemini", true, List.of(), true, ProbeResult.reachable(50L));
        when(registry.list()).thenReturn(List.of(gemini));
        when(activity.activeByModelKey(java.util.Set.of("gemini-2.5-flash")))
                .thenReturn(Map.of("gemini-2.5-flash", true));

        ProviderOverview overview = controller.overview();

        assertThat(overview.categories()).hasSize(1);
        assertThat(overview.categories().get(0).providers()).hasSize(1);
        assertThat(overview.categories().get(0).providers().get(0).key()).isEqualTo("gemini");
    }

    @Test
    void modelsReturnsVendorModelsOrThrowsNotFound() {
        RegisteredProvider gemini = provider("gemini", true, List.of(), true, ProbeResult.reachable(50L));
        VendorModels vendorModels = new VendorModels(List.of(new VendorModel("gemini-2.5-flash", "Flash")), null);
        when(gemini.listModels()).thenReturn(vendorModels);
        when(registry.find("gemini")).thenReturn(Optional.of(gemini));
        when(registry.find("missing")).thenReturn(Optional.empty());

        assertThat(controller.models("gemini")).isSameAs(vendorModels);
        assertThatThrownBy(() -> controller.models("missing"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> {
                    LlmProblemException ex = (LlmProblemException) e;
                    assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.code()).isEqualTo("ai-provider-not-found");
                });
    }

    @Test
    void testHandlesAllDecisionKinds() {
        RegisteredProvider missingCfg = provider("fal", false, List.of("FAL_API_KEY"), true,
                ProbeResult.reachable(10L));
        RegisteredProvider configOnly = provider("ideogram", true, List.of(), false, ProbeResult.notTested());
        ProbeResult liveOk = ProbeResult.reachable(42L);
        RegisteredProvider liveProvider = provider("gemini", true, List.of(), true, liveOk);

        when(registry.find("unknown")).thenReturn(Optional.empty());
        when(registry.find("fal")).thenReturn(Optional.of(missingCfg));
        when(registry.find("ideogram")).thenReturn(Optional.of(configOnly));
        when(registry.find("gemini")).thenReturn(Optional.of(liveProvider));

        assertThatThrownBy(() -> controller.test("unknown"))
                .isInstanceOf(LlmProblemException.class)
                .satisfies(e -> assertThat(((LlmProblemException) e).code()).isEqualTo("ai-provider-not-found"));

        assertThat(controller.test("fal")).isEqualTo(ProbeResult.missingConfig(List.of("FAL_API_KEY")));
        assertThat(controller.test("ideogram")).isEqualTo(ProbeResult.notTested());
        assertThat(controller.test("gemini")).isSameAs(liveOk);
    }
}
