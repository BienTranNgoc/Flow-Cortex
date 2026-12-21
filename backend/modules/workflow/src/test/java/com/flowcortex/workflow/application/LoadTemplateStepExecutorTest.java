package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LoadTemplateStepExecutorTest {

    private WorkflowDataEntryRepository entries;
    private LoadTemplateStepExecutor executor;

    @BeforeEach
    void setUp() {
        entries = mock(WorkflowDataEntryRepository.class);
        executor = new LoadTemplateStepExecutor(entries);
    }

    @Test
    void reportsMetadataAndLoadsTemplate() {
        assertThat(executor.type()).isEqualTo(LoadTemplateStepExecutor.TYPE);
        assertThat(executor.mode()).isEqualTo(StepExecutor.Mode.INLINE);
        assertThat(executor.maxRuntime()).isEqualTo(FailStepExecutor.INLINE_MAX_RUNTIME);

        UUID runId = UUID.randomUUID();
        String templateJson = "{\"data\":{\"tone\":\"warm\",\"defaults\":{\"lang\":\"vi\"}},"
                + "\"inputs\":{\"fields\":{\"topic\":{\"required\":true},\"lang\":{\"required\":false}}}}";
        WorkflowDataEntry entry = new WorkflowDataEntry(UUID.randomUUID(), UUID.randomUUID(), "brief", "template",
                templateJson, templateJson.length(), Instant.now());
        when(entries.findTemplateForRun(runId, "brief")).thenReturn(Optional.of(entry));

        StepContext ctx = new StepContext(runId, UUID.randomUUID(), 1, "load_template", (short) 1,
                "{\"template\":\"brief\",\"topic\":\"coffee\"}", null, null);
        String out = executor.execute(ctx);

        assertThat(out).contains("\"tone\":\"warm\"").contains("\"topic\":\"coffee\"").contains("\"lang\":\"vi\"");
    }

    @Test
    void throwsStepFailedExceptionWhenTemplateLoadFails() {
        UUID runId = UUID.randomUUID();
        when(entries.findTemplateForRun(runId, "missing")).thenReturn(Optional.empty());

        StepContext ctx = new StepContext(runId, UUID.randomUUID(), 1, "load_template", (short) 1,
                "{\"template\":\"missing\"}", null, null);
        assertThatThrownBy(() -> executor.execute(ctx))
                .isInstanceOf(StepFailedException.class)
                .satisfies(ex -> assertThat(((StepFailedException) ex).code()).isEqualTo(TemplateLoad.NOT_FOUND));
    }
}
