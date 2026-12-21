package com.flowcortex.asset.application;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.flowcortex.asset.domain.SourceType;
import com.flowcortex.media.api.RunInputsBound;
import com.flowcortex.workflow.api.WorkflowRunCompleted;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssetRegistrationListenerTest {

    private final AssetRegistry registry = mock(AssetRegistry.class);
    private final AssetRegistrationListener listener = new AssetRegistrationListener(registry);

    @Test
    void announcesRunOutputsOnWorkflowRunCompleted() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        listener.on(new WorkflowRunCompleted(runId, ownerId));

        verify(registry).announce(SourceType.RUN_OUTPUTS, runId, ownerId);
    }

    @Test
    void announcesRunInputsOnRunInputsBound() {
        UUID runId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        listener.on(new RunInputsBound(runId, ownerId));

        verify(registry).announce(SourceType.RUN_INPUTS, runId, ownerId);
    }
}
