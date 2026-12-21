package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowStep;
import com.flowcortex.workflow.domain.WorkflowVersion;
import com.flowcortex.workflow.infrastructure.WorkflowStepRepository;
import com.flowcortex.workflow.infrastructure.WorkflowVersionRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ServedDefinitionsTest {

    @Test
    void resolvesLivePinnedPointerAndThrowsWhenPointedVersionIsGone() {
        WorkflowStepRepository steps = mock(WorkflowStepRepository.class);
        WorkflowVersionRepository versions = mock(WorkflowVersionRepository.class);
        ServedDefinitions served = new ServedDefinitions(steps, versions);

        UUID callerId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID ownWfId = UUID.randomUUID();
        UUID pinnedWfId = UUID.randomUUID();
        UUID pointerWfId = UUID.randomUUID();
        UUID brokenWfId = UUID.randomUUID();
        UUID pointerVerId = UUID.randomUUID();
        UUID missingVerId = UUID.randomUUID();

        Workflow own = mock(Workflow.class);
        when(own.getId()).thenReturn(ownWfId);
        when(own.getOwnerId()).thenReturn(callerId);
        when(own.isSystemOwned()).thenReturn(false);

        Workflow pinnedWf = mock(Workflow.class);
        when(pinnedWf.getId()).thenReturn(pinnedWfId);
        when(pinnedWf.getOwnerId()).thenReturn(ownerId);
        when(pinnedWf.isSystemOwned()).thenReturn(false);
        when(pinnedWf.getPublishedVersionId()).thenReturn(null);

        Workflow pointerWf = mock(Workflow.class);
        when(pointerWf.getId()).thenReturn(pointerWfId);
        when(pointerWf.getOwnerId()).thenReturn(ownerId);
        when(pointerWf.isSystemOwned()).thenReturn(false);
        when(pointerWf.getPublishedVersionId()).thenReturn(pointerVerId);

        WorkflowStep liveStep = mock(WorkflowStep.class);
        when(steps.findByWorkflowIdOrderByStepOrderAsc(ownWfId)).thenReturn(List.of(liveStep));

        String snap = "{\"steps\":[{\"id\":\"" + UUID.randomUUID()
                + "\",\"stepOrder\":1,\"name\":\"S1\",\"type\":\"llm_text\"}]}";
        WorkflowVersion pinnedVer = mock(WorkflowVersion.class);
        when(pinnedVer.getWorkflowId()).thenReturn(pinnedWfId);
        when(pinnedVer.getVersion()).thenReturn(2);
        when(pinnedVer.getSnapshot()).thenReturn(snap);

        WorkflowVersion pointerVer = mock(WorkflowVersion.class);
        when(pointerVer.getId()).thenReturn(pointerVerId);
        when(pointerVer.getVersion()).thenReturn(3);
        when(pointerVer.getSnapshot()).thenReturn(snap);

        when(versions.findPinnedBy(callerId, List.of(pinnedWfId, pointerWfId))).thenReturn(List.of(pinnedVer));
        when(versions.findByIdIn(Set.of(pointerVerId))).thenReturn(List.of(pointerVer));

        Map<UUID, ServedDefinitions.ServedSteps> result = served.servedFor(List.of(own, pinnedWf, pointerWf), callerId);
        assertThat(result.get(ownWfId).version()).isNull();
        assertThat(result.get(ownWfId).steps()).containsExactly(liveStep);
        assertThat(result.get(pinnedWfId).version()).isEqualTo(2);
        assertThat(result.get(pointerWfId).version()).isEqualTo(3);

        assertThat(served.stepsFor(own, callerId)).containsExactly(liveStep);

        Workflow broken = mock(Workflow.class);
        when(broken.getId()).thenReturn(brokenWfId);
        when(broken.getOwnerId()).thenReturn(ownerId);
        when(broken.isSystemOwned()).thenReturn(false);
        when(broken.getPublishedVersionId()).thenReturn(missingVerId);
        when(versions.findPinnedBy(callerId, List.of(brokenWfId))).thenReturn(List.of());
        when(versions.findByIdIn(Set.of(missingVerId))).thenReturn(List.of());

        assertThatThrownBy(() -> served.stepsFor(broken, callerId)).isInstanceOf(IllegalStateException.class);
    }
}
