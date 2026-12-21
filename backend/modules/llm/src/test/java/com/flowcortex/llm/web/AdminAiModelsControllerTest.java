package com.flowcortex.llm.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.registry.LlmModelService;
import com.flowcortex.llm.registry.LlmModelService.AiModel;
import com.flowcortex.llm.registry.ModelEntryRules.ModelDraft;
import com.flowcortex.llm.registry.ProbeResult;
import com.flowcortex.llm.web.AdminAiModelsController.ModelRequest;
import com.flowcortex.shared.web.PageView;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class AdminAiModelsControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");

    private final LlmModelService models = mock(LlmModelService.class);
    private final AdminAiModelsController controller = new AdminAiModelsController(models);

    private static AiModel sampleModel() {
        return new AiModel("gemini-2.5-flash", "gemini", "Gemini Flash", 4096, true, false, true, 1, NOW, NOW);
    }

    @Test
    void listGetDeleteAndTestDelegateToService() {
        PageView<AiModel> page = new PageView<>(List.of(sampleModel()), 0, 25, 1);
        ProbeResult probe = ProbeResult.reachable(120L);
        when(models.page(0, 25)).thenReturn(page);
        when(models.get("gemini-2.5-flash")).thenReturn(sampleModel());
        when(models.test("gemini-2.5-flash")).thenReturn(probe);

        assertThat(controller.list(0, 25)).isSameAs(page);
        assertThat(controller.get("gemini-2.5-flash")).isEqualTo(sampleModel());
        assertThat(controller.test("gemini-2.5-flash")).isSameAs(probe);

        ResponseEntity<Void> deleted = controller.delete("gemini-2.5-flash");
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(models).delete("gemini-2.5-flash");
    }

    @Test
    void createAndReplaceStripFieldsAndConvertDisplayOrder() {
        AiModel model = sampleModel();
        ArgumentCaptor<ModelDraft> createCaptor = ArgumentCaptor.forClass(ModelDraft.class);
        ArgumentCaptor<ModelDraft> replaceCaptor = ArgumentCaptor.forClass(ModelDraft.class);
        when(models.create(createCaptor.capture())).thenReturn(model);
        when(models.replace(eq("gemini-2.5-flash"), replaceCaptor.capture())).thenReturn(model);

        ResponseEntity<AiModel> created = controller.create(new ModelRequest(
                " gemini-2.5-flash ", " gemini ", " Gemini Flash ", 2048, true, false, true, 5));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isSameAs(model);
        assertThat(createCaptor.getValue()).isEqualTo(
                new ModelDraft("gemini-2.5-flash", "gemini", "Gemini Flash", 2048, true, false, true, (short) 5));

        AiModel replaced = controller.replace("gemini-2.5-flash",
                new ModelRequest("gemini-2.5-flash", "gemini", "Gemini Flash", null, null, null, null, null));
        assertThat(replaced).isSameAs(model);
        assertThat(replaceCaptor.getValue().displayOrder()).isNull();
    }
}
