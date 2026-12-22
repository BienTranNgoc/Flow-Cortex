package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

/** The {@code save_template} step writes as the run's owner, in the shape {@code load_template} reads. */
class SaveTemplateStepExecutorTest {

    private static final UUID RUN = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final String CONFIG = "{\"key\":\"promo\"}";

    private final WorkflowRunRepository runs = mock(WorkflowRunRepository.class);
    private final WorkflowDataStore store = mock(WorkflowDataStore.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<WorkflowDataStore> provider = mock(ObjectProvider.class);
    private final SaveTemplateStepExecutor executor = new SaveTemplateStepExecutor(runs, provider);

    @BeforeEach
    void aRunOfTheOwner() {
        WorkflowRun run = mock(WorkflowRun.class);
        when(run.getOwnerId()).thenReturn(OWNER);
        when(run.getWorkflowId()).thenReturn(WORKFLOW);
        when(runs.findById(RUN)).thenReturn(Optional.of(run));
        when(provider.getObject()).thenReturn(store);
        when(store.put(any(), any(), any(), any(JsonNode.class), any())).thenAnswer(call -> new WorkflowDataStore.Entry(
                call.getArgument(2), call.getArgument(3), "template", 12, false, Instant.EPOCH,
                Instant.EPOCH));
    }

    private String execute(String input, String config) {
        return executor.execute(new StepContext(RUN, UUID.randomUUID(), 2, "save_template", (short) 1, input, config,
                null));
    }

    private String savedFor(String input) {
        execute(input, CONFIG);
        ArgumentCaptor<JsonNode> value = ArgumentCaptor.forClass(JsonNode.class);
        verify(store).put(eq(Caller.member(OWNER)), eq(WORKFLOW), eq("promo"), value.capture(), eq("template"));
        return value.getValue().toString();
    }

    @Test
    void anObjectBecomesTheTemplatesDataAndTheOutputNamesTheKey() {
        assertThat(savedFor("{\"brief\":\"Sale\"}")).isEqualTo("{\"data\":{\"brief\":\"Sale\"}}");
        assertThat(execute("{\"brief\":\"Sale\"}", CONFIG)).isEqualTo("{\"template\":\"promo\",\"sizeBytes\":12}");
    }

    @Test
    void aFullTemplateIsSavedAsItIs() {
        String template = "{\"data\":{\"brief\":\"Sale\"},\"inputs\":{\"fields\":{\"name\":{\"required\":true}}}}";

        assertThat(savedFor(template)).isEqualTo(template);
    }

    @Test
    void plainTextIsSavedUnderText() {
        assertThat(savedFor("Xin chào")).isEqualTo("{\"data\":{\"text\":\"Xin chào\"}}");
    }

    @Test
    void aMemberWhoDoesNotOwnTheWorkflowIsRefused() {
        when(store.put(any(), any(), any(), any(JsonNode.class), any())).thenThrow(new LocalizedStatusException(
                HttpStatus.FORBIDDEN, new LocalizedMessage("workflow.notOwner")));

        assertThatThrownBy(() -> execute("{}", CONFIG)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo("save_template_not_owner"));
    }

    @Test
    void anEmptyInputAndABadKeyAreRefused() {
        assertThatThrownBy(() -> execute(" ", CONFIG)).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo("save_template_invalid"));
        assertThatThrownBy(() -> execute("{}", "{\"key\":\"a b\"}")).isInstanceOfSatisfying(StepFailedException.class,
                e -> assertThat(e.code()).isEqualTo("step_config_invalid"));
    }
}
