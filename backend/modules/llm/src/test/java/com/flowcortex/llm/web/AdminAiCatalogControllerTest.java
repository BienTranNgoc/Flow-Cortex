package com.flowcortex.llm.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.AdapterStatus;
import com.flowcortex.llm.api.ModelDescriptor;
import com.flowcortex.llm.catalog.ModelCatalogService;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityDraft;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityList;
import com.flowcortex.llm.catalog.ModelCatalogService.CapabilityView;
import com.flowcortex.llm.catalog.ModelCatalogService.CatalogResolution;
import com.flowcortex.llm.catalog.ModelCatalogService.ModelView;
import com.flowcortex.llm.catalog.ModelRowRules.ModelRowDraft;
import com.flowcortex.llm.web.AdminAiCatalogController.CapabilityRequest;
import com.flowcortex.llm.web.AdminAiCatalogController.CapabilitySwitchRequest;
import com.flowcortex.llm.web.AdminAiCatalogController.ModelCreateRequest;
import com.flowcortex.llm.web.AdminAiCatalogController.ModelReplaceRequest;
import com.flowcortex.shared.web.PageView;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class AdminAiCatalogControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");

    private final ModelCatalogService catalog = mock(ModelCatalogService.class);
    private final AdminAiCatalogController controller = new AdminAiCatalogController(catalog);

    private static CapabilityView capabilityView() {
        return new CapabilityView("translate", "transform", "edit", "languages", true, true, true, 1, 1,
                new CatalogResolution("RESOLVED", "gemini-2.5-flash", List.of("gemini-2.5-flash")), NOW, NOW);
    }

    private static ModelView modelView() {
        return new ModelView("translate", "gemini-2.5-flash", "gemini", "Google", "Gemini", "text", true, false,
                "standard", AdapterStatus.READY, null, NOW, NOW);
    }

    @Test
    void listAndGetCapabilitiesDelegateToService() {
        CapabilityList list = new CapabilityList(List.of(capabilityView()), List.of("missing"));
        when(catalog.capabilities()).thenReturn(list);
        when(catalog.capability("translate")).thenReturn(capabilityView());

        assertThat(controller.listCapabilities()).isSameAs(list);
        assertThat(controller.getCapability("translate")).isEqualTo(capabilityView());
    }

    @Test
    void replaceAndSwitchCapabilityForwardDraftAndFlag() {
        CapabilityView view = capabilityView();
        when(catalog.replaceCapability("translate", new CapabilityDraft("transform", "edit", "languages")))
                .thenReturn(view);
        when(catalog.switchCapability("translate", false)).thenReturn(view);

        assertThat(controller.replaceCapability("translate", new CapabilityRequest("transform", "edit", "languages")))
                .isSameAs(view);
        assertThat(controller.switchCapability("translate", new CapabilitySwitchRequest(false))).isSameAs(view);
    }

    @Test
    void listGetDeleteModelsAndDescriptorsDelegate() {
        PageView<ModelView> page = new PageView<>(List.of(modelView()), 0, 20, 1);
        List<ModelDescriptor> descriptors = List.of();
        when(catalog.models("translate", 0, 20)).thenReturn(page);
        when(catalog.model("translate", "gemini-2.5-flash")).thenReturn(modelView());
        when(catalog.descriptors()).thenReturn(descriptors);

        assertThat(controller.listModels("translate", 0, 20)).isSameAs(page);
        assertThat(controller.getModel("translate", "gemini-2.5-flash")).isEqualTo(modelView());
        assertThat(controller.listDescriptors()).isSameAs(descriptors);

        ResponseEntity<Void> deleted = controller.deleteModel("translate", "gemini-2.5-flash");
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(catalog).deleteModel("translate", "gemini-2.5-flash");
    }

    @Test
    void createModelNormalizesBlankLabelsAndAppliesDefaults() {
        ModelView view = modelView();
        ArgumentCaptor<ModelRowDraft> captor = ArgumentCaptor.forClass(ModelRowDraft.class);
        when(catalog.createModel(eq("translate"), captor.capture())).thenReturn(view);

        ResponseEntity<ModelView> response = controller.createModel("translate",
                new ModelCreateRequest("gemini-2.5-flash", "gemini", "  ", null, "text", null, null, "standard"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isSameAs(view);
        ModelRowDraft draft = captor.getValue();
        assertThat(draft.vendorLabel()).isNull();
        assertThat(draft.makerLabel()).isNull();
        assertThat(draft.enabled()).isTrue();
        assertThat(draft.notImplemented()).isFalse();
    }

    @Test
    void createModelKeepsExplicitFlagsAndStripsLabels() {
        ModelView view = modelView();
        ArgumentCaptor<ModelRowDraft> captor = ArgumentCaptor.forClass(ModelRowDraft.class);
        when(catalog.createModel(eq("translate"), captor.capture())).thenReturn(view);

        controller.createModel("translate",
                new ModelCreateRequest("gemini-2.5-flash", "gemini", " Google ", " DeepMind ", "text",
                        false, true, "cheap"));

        ModelRowDraft draft = captor.getValue();
        assertThat(draft.vendorLabel()).isEqualTo("Google");
        assertThat(draft.makerLabel()).isEqualTo("DeepMind");
        assertThat(draft.enabled()).isFalse();
        assertThat(draft.notImplemented()).isTrue();
    }

    @Test
    void replaceModelHandlesNullAndExplicitFlags() {
        ModelView view = modelView();
        ArgumentCaptor<ModelRowDraft> captor = ArgumentCaptor.forClass(ModelRowDraft.class);
        when(catalog.replaceModel(eq("translate"), eq("gemini-2.5-flash"), captor.capture())).thenReturn(view);

        assertThat(controller.replaceModel("translate", "gemini-2.5-flash",
                new ModelReplaceRequest("gemini", " Google ", "  ", "text", null, true, "premium"))).isSameAs(view);
        assertThat(controller.replaceModel("translate", "gemini-2.5-flash",
                new ModelReplaceRequest("gemini", null, "Maker", "text", false, false, null))).isSameAs(view);

        List<ModelRowDraft> drafts = captor.getAllValues();
        assertThat(drafts.get(0).vendorLabel()).isEqualTo("Google");
        assertThat(drafts.get(0).makerLabel()).isNull();
        assertThat(drafts.get(0).enabled()).isTrue();
        assertThat(drafts.get(0).notImplemented()).isTrue();

        assertThat(drafts.get(1).vendorLabel()).isNull();
        assertThat(drafts.get(1).makerLabel()).isEqualTo("Maker");
        assertThat(drafts.get(1).enabled()).isFalse();
        assertThat(drafts.get(1).notImplemented()).isFalse();
    }
}
