package com.flowcortex.workflow.application.advideo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.credit.api.CreditAccounts;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdVideoPresetCatalogTest {

    private final AdVideoPresetCatalog catalog = new AdVideoPresetCatalog();

    @Test
    void templatesAndPresetsAreExposed() {
        assertThat(catalog.templates()).extracting(AdVideoPresetCatalog.TemplateSpec::id)
                .containsExactly("showroom-v1", "mc-v1");
        assertThat(catalog.mcPresets()).extracting(AdVideoPresetCatalog.McPreset::id)
                .containsExactly("mc-nu-tre", "mc-nu-thanh-lich", "mc-nam-nang-dong");
        assertThat(catalog.backgroundPresets()).extracting(AdVideoPresetCatalog.BackgroundPreset::id)
                .containsExactly("bg-studio-minimal", "bg-warm-wood", "bg-luxury-dark", "bg-cafe-modern");
    }

    @Test
    void marksMcTemplateAvailableWhenEnabledAndMcWorkflowHasMcSteps() {
        WorkflowStepRepository steps = mock(WorkflowStepRepository.class);
        when(steps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.ID)).thenReturn(List.of());
        when(steps.findByWorkflowIdOrderByStepOrderAsc(AdVideoWorkflow.MC_ID)).thenReturn(List.of(
                new WorkflowStep(UUID.randomUUID(), AdVideoWorkflow.MC_ID, (short) 5, "kf", "generate_keyframe", null),
                new WorkflowStep(UUID.randomUUID(), AdVideoWorkflow.MC_ID, (short) 8, "ls", "lipsync_video", null)));

        AdVideoPresetCatalog enabledCatalog = new AdVideoPresetCatalog(true, steps);
        assertThat(enabledCatalog.templates())
                .filteredOn(t -> "mc-v1".equals(t.id()))
                .singleElement()
                .extracting(AdVideoPresetCatalog.TemplateSpec::available)
                .isEqualTo(true);
    }

    @Test
    void quotesTheSingleClipShowroomLayoutWhenNoDefinitionIsInstalled() {
        CreditAccounts credits = mock(CreditAccounts.class);
        when(credits.enabled()).thenReturn(true);

        catalog.templates(credits);

        verify(credits).estimate(List.of(
                "generate_script", "generate_storyboard", "generate_speech", "generate_video", "render_video"));
    }

    @Test
    void rejectsUnknownCategoryOrPathTraversal() {
        assertThatThrownBy(() -> catalog.loadPresetImage("mc", "../secret"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> catalog.loadPresetImage("backgrounds", "../secret"))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> catalog.loadPresetImage("unknown", "mc-nu-tre"))
                .isInstanceOf(NotFoundException.class);
    }
}
