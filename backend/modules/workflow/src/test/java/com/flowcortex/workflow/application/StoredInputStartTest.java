package com.flowcortex.workflow.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.flowcortex.workflow.api.WorkflowRunService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StoredInputStartTest {

    private final WorkflowRunService runs = mock(WorkflowRunService.class);
    private final UUID owner = UUID.randomUUID();
    private final UUID workflow = UUID.randomUUID();

    @Test
    void storedAnswersStartAsAnswersAndTheSameTextWithoutTheMarkStartsAsText() {
        String json = "{\"topic\":\"Tea\"}";

        StoredInputStart.start(runs, owner, workflow, json, true, true, "key-1");
        StoredInputStart.start(runs, owner, workflow, json, false, false, "key-2");

        verify(runs).startRun(owner, workflow, Map.of("topic", "Tea"), null, true, "key-1");
        verify(runs).startRun(owner, workflow, json, null, null, null, false, "key-2");
        verifyNoMoreInteractions(runs);
    }
}
