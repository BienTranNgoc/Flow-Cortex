package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.trash.api.PurgeOutcome;
import com.flowcortex.trash.api.RestoreOutcome;
import com.flowcortex.trash.api.TrashBin;
import com.flowcortex.trash.api.TrashItemRef;
import com.flowcortex.trash.api.TrashRecord;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore.PausedSchedule;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** {@link WorkflowTrash} and {@link WorkflowTrashProvider}; the statements run in {@code WorkflowTrashIT}. */
class WorkflowTrashTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");
    private static final UUID ANA = UUID.randomUUID();
    private static final UUID BEN = UUID.randomUUID();

    private final WorkflowTrashStore store = mock(WorkflowTrashStore.class);
    private final TrashBin bin = mock(TrashBin.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final WorkflowTrash trash = new WorkflowTrash(store, bin, events, clock);
    private final WorkflowTrashProvider provider = new WorkflowTrashProvider(store, media, clock);
    private final Workflow workflow = new Workflow(UUID.randomUUID(), ANA, "Dub", true);

    @Test
    void theOwnersDeleteIsRecordedAndRingsOnlyForOtherMembersSchedules() {
        when(store.pauseSchedules(workflow.getId(), "workflowUnavailable", NOW)).thenReturn(List.of(
                new PausedSchedule(UUID.randomUUID(), ANA), new PausedSchedule(UUID.randomUUID(), BEN)));

        trash.deleted(workflow, ANA);

        verify(bin).record(new TrashRecord("workflow", workflow.getId().toString(), ANA, ANA, "Dub",
                "trash.location.workflows"));
        ArgumentCaptor<Object> notice = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(notice.capture());
        verifyNoMoreInteractions(events);
        assertThat(notice.getValue()).isInstanceOfSatisfying(NotificationRequested.class,
                requested -> assertThat(requested.toString()).contains(BEN.toString()));
    }

    @Test
    void aStaffDeleteStaysOutOfTheOwnersTrash() {
        trash.deleted(workflow, BEN);

        verify(bin, never()).record(any());
    }

    @Test
    void anEntryWithoutATrashedRowIsGone() {
        TrashItemRef missing = new TrashItemRef("workflow", UUID.randomUUID().toString(), ANA);
        TrashItemRef malformed = new TrashItemRef("workflow", "not-a-uuid", ANA);

        assertThat(provider.restore(missing)).isEqualTo(new RestoreOutcome.Gone());
        assertThat(provider.purge(missing)).isEqualTo(new PurgeOutcome.Gone());
        assertThat(provider.purge(malformed)).isEqualTo(new PurgeOutcome.Gone());
        verify(store, never()).purge(any(), any());
    }

    @Test
    void aWorkflowWithALiveRunIsNotPurged() {
        when(store.lockTrashed(workflow.getId(), ANA)).thenReturn(true);
        when(store.hasLiveRun(workflow.getId())).thenReturn(true);

        assertThat(provider.purge(new TrashItemRef("workflow", workflow.getId().toString(), ANA)))
                .isEqualTo(new PurgeOutcome.Blocked("workflow.trash.running"));
        verify(store, never()).purge(any(), any());
    }
}
