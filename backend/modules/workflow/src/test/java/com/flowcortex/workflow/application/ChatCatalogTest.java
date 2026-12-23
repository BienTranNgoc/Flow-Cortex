package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.workflow.api.ChatWorkflowView;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.api.CheckedAnswers;
import com.flowcortex.workflow.api.InputField;
import com.flowcortex.workflow.api.WorkflowCostEstimator;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowVersionRepository;
import jakarta.validation.Validation;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link WorkflowServiceImpl#listChatCatalog}. */
class ChatCatalogTest {

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final WorkflowStepRepository workflowStepRepository = mock(WorkflowStepRepository.class);
    private final WorkflowCostEstimator costs = mock(WorkflowCostEstimator.class);
    private final StepExecutorRegistry registry =
            new StepExecutorRegistry(mock(MediaJobs.class), Clock.systemUTC());
    private final WorkflowVersionRepository versionRepository = mock(WorkflowVersionRepository.class);
    private final WorkflowServiceImpl service = new WorkflowServiceImpl(mock(WorkflowTrash.class),
            workflowRepository, workflowStepRepository, registry,
            new WorkflowWriteAccess(workflowRepository, registry,
                    Validation.buildDefaultValidatorFactory().getValidator(), CatalogFixtures.UNPRIMED,
                    CatalogFixtures.messages()),
            new VersionWriter(versionRepository, workflowRepository, workflowStepRepository),
            new ServedDefinitions(workflowStepRepository, versionRepository), costs,
            mock(com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository.class));
    private final UUID memberId = UUID.randomUUID();

    @Test
    void aWorkflowWhoseFirstStepIsInlineTakesText() {
        Workflow workflow = visible(UUID.randomUUID(), "Echo", "echo", "fail");

        List<ChatWorkflowView> catalog = service.listChatCatalog(memberId);

        assertThat(catalog).singleElement().satisfies(entry -> {
            assertThat(entry.id()).isEqualTo(workflow.getId());
            assertThat(entry.name()).isEqualTo("Echo");
            assertThat(entry.stepTypes()).containsExactly("echo", "fail");
            assertThat(entry.inputKind()).isEqualTo("text");
        });
    }

    @Test
    void aWorkflowWhoseFirstStepIsRemoteTakesAnImage() {
        visible(UUID.randomUUID(), "Probe", "probe", "echo");

        assertThat(service.listChatCatalog(memberId)).singleElement()
                .satisfies(entry -> assertThat(entry.inputKind()).isEqualTo("image"));
    }

    @Test
    void aWorkflowThatStartsByReadingADocumentTakesADocument() {
        visible(UUID.randomUUID(), "Summary", "document.read", "echo");

        assertThat(service.listChatCatalog(memberId)).singleElement()
                .satisfies(entry -> assertThat(entry.inputKind()).isEqualTo("document"));
    }

    @Test
    void theAdVideoWorkflowIsItsOwnKindWhateverItsFirstStep() {
        visible(AdVideoWorkflow.ID, "Ad Video", "generate_script", "render_video");

        assertThat(service.listChatCatalog(memberId)).singleElement()
                .satisfies(entry -> assertThat(entry.inputKind()).isEqualTo("ad_video"));
    }

    @Test
    void estimatedCreditsMatchTheRunFormWhileCreditsAreOn() {
        visible(UUID.randomUUID(), "Echo", "echo", "fail");
        when(costs.estimatedCredits(argThat(steps -> steps.size() == 2
                && "echo".equals(steps.get(0).type()) && "fail".equals(steps.get(1).type())))).thenReturn(42L);

        assertThat(service.listChatCatalog(memberId)).singleElement()
                .satisfies(entry -> assertThat(entry.estimatedCredits()).isEqualTo(42L));
    }

    @Test
    void estimatedCreditsAreNullWhileCreditsAreOff() {
        visible(UUID.randomUUID(), "Echo", "echo");
        when(costs.estimatedCredits(any())).thenReturn(null);

        assertThat(service.listChatCatalog(memberId)).singleElement()
                .satisfies(entry -> assertThat(entry.estimatedCredits()).isNull());
    }

    @Test
    void checkedAnswersStartTheSameRunAfterADefaultChanges() {
        CheckedAnswers card = service.checkAnswers(List.of(shortText("tone", "Warm"), shortText("note", null)),
                Map.of());

        assertThat(card.answers()).containsExactly(Map.entry("tone", "Warm"));
        assertThat(InputAnswers.check(List.of(shortText("tone", "Cold"), shortText("note", "New")),
                new HashMap<>(card.values())).values()).containsExactly(Map.entry("tone", "Warm"));
    }

    private static InputField shortText(String key, String defaultValue) {
        return new InputField(key, key, null, InputField.SHORT_TEXT, false, defaultValue, null, null, null, null);
    }

    private Workflow visible(UUID id, String name, String... types) {
        Workflow workflow = new Workflow(id, UUID.randomUUID(), name, true);
        List<WorkflowStep> steps = new java.util.ArrayList<>();
        for (int i = 0; i < types.length; i++) {
            steps.add(new WorkflowStep(UUID.randomUUID(), id, (short) (i + 1), "s" + i, types[i], null));
        }
        when(workflowRepository.findAllVisibleTo(memberId)).thenReturn(List.of(workflow));
        when(workflowStepRepository.findByWorkflowIdOrderByStepOrderAsc(id)).thenReturn(steps);
        return workflow;
    }
}
