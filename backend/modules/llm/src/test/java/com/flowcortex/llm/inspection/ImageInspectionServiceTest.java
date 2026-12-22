package com.flowcortex.llm.inspection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.llm.api.CapabilityDeclarations;
import com.flowcortex.llm.api.CapabilityState;
import com.flowcortex.llm.api.ImageInspection;
import com.flowcortex.llm.api.LlmImage;
import com.flowcortex.llm.api.LlmJsonResult;
import com.flowcortex.llm.api.LlmSlotRequest;
import com.flowcortex.llm.api.LlmSlots;
import com.flowcortex.llm.api.ModelCatalog;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

class ImageInspectionServiceTest {
    private final LlmSlots slots = mock(LlmSlots.class);
    private final ModelCatalog catalog = mock(ModelCatalog.class);
    private final CapabilityDeclarations declarations = mock(CapabilityDeclarations.class);
    private final ImageInspectionService inspection = new ImageInspectionService(slots, catalog, declarations,
            new JsonMapper());
    private final ImageInspection.Request request = new ImageInspection.Request(ImageInspection.Profile.AD_VIDEO,
            "Mũ bảo hiểm", "Kính trong", null,
            List.of(new LlmImage("mc", "image/jpeg", new byte[]{1})));

    @Test
    void disabledCapabilitySkipsTheProvider() {
        when(catalog.capabilityState(ImageInspection.CAPABILITY)).thenReturn(CapabilityState.OFF);
        inspection.register();
        verify(declarations).declare(List.of(ImageInspection.CAPABILITY));
        assertThat(inspection.inspect(request).status()).isEqualTo(ImageInspection.Status.SKIPPED);
        verifyNoInteractions(slots);
    }

    @Test
    void bindsImageLabelsToTypedFindingsAndRejectsAnInventedTarget() {
        when(catalog.capabilityState(ImageInspection.CAPABILITY)).thenReturn(CapabilityState.ON);
        when(slots.canServe("image-inspection")).thenReturn(true);
        when(slots.generateJson(any())).thenReturn(
                new LlmJsonResult.Answered("""
                        {"findings":[{"target":"mc","code":"MC_FACE_UNCLEAR"}]}
                        """, "fixture", 0, 0),
                new LlmJsonResult.Answered("""
                        {"findings":[{"target":"background","code":"BACKGROUND_CONFLICT"}]}
                        """, "fixture", 0, 0));
        assertThat(inspection.inspect(request).findings()).containsExactly(
                new ImageInspection.Finding("mc", ImageInspection.Code.MC_FACE_UNCLEAR));
        var call = ArgumentCaptor.forClass(LlmSlotRequest.class);
        verify(slots).generateJson(call.capture());
        assertThat(call.getValue().images()).extracting(LlmImage::label).containsExactly("mc");
        assertThat(call.getValue().systemInstruction()).contains("visible evidence");
        assertThat(inspection.inspect(request).status()).isEqualTo(ImageInspection.Status.UNAVAILABLE);
    }
}
