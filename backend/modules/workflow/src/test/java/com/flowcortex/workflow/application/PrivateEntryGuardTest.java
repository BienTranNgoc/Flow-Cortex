package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.workflow.infrastructure.RunDataStoreUseStore;
import com.flowcortex.workflow.infrastructure.RunDataStoreUseStore.StepUse;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A run counts as private while any entry it read is not marked. */
class PrivateEntryGuardTest {

    private static final UUID RUN = UUID.randomUUID();
    private static final UUID WORKFLOW = UUID.randomUUID();
    private static final StepUse READS_NOTES = new StepUse(RUN, WORKFLOW, "echo", "{data:notes}", "50%");

    private final RunDataStoreUseStore uses = mock(RunDataStoreUseStore.class);
    private final WorkflowDataEntryRepository entries = mock(WorkflowDataEntryRepository.class);
    private final PrivateEntryGuard guard = new PrivateEntryGuard(uses, entries);

    private record Marked(UUID getWorkflowId, String getKey) implements WorkflowDataEntryRepository.EntryKey {
    }

    private Map<UUID, String> privateKeys(StepUse... reads) {
        when(uses.findReads(anyCollection())).thenReturn(List.of(reads));
        return guard.privateKeys(List.of(RUN));
    }

    private void marked(Marked... places) {
        when(entries.findMarkedKeys(anyCollection())).thenReturn(List.of(places));
    }

    @Test
    void aReadEntryCountsUntilItIsMarked() {
        assertThat(privateKeys(READS_NOTES)).isEqualTo(Map.of(RUN, "notes"));

        marked(new Marked(WORKFLOW, "notes"));
        assertThat(privateKeys(READS_NOTES)).isEmpty();
    }

    @Test
    void aMarkOnAnotherWorkflowsEntryOfTheSameKeyDoesNotCount() {
        marked(new Marked(UUID.randomUUID(), "notes"));

        assertThat(privateKeys(READS_NOTES)).isEqualTo(Map.of(RUN, "notes"));
    }

    @Test
    void oneUnmarkedEntryAmongMarkedOnesIsNamed() {
        marked(new Marked(WORKFLOW, "notes"));

        assertThat(privateKeys(READS_NOTES, new StepUse(RUN, WORKFLOW, "echo", "{data:prices}", "1")))
                .isEqualTo(Map.of(RUN, "prices"));
    }

    @Test
    void aLoadedTemplateIsReadByTheKeyInItsInputAlsoWhenThatInputIsAnEntry() {
        assertThat(privateKeys(new StepUse(RUN, WORKFLOW, "load_template", null, "{\"template\":\"promo\"}")))
                .isEqualTo(Map.of(RUN, "promo"));

        marked(new Marked(WORKFLOW, "choice"));
        assertThat(privateKeys(
                new StepUse(RUN, WORKFLOW, "load_template", "{data:choice}", "{\"template\":\"promo\"}")))
                .isEqualTo(Map.of(RUN, "promo"));
    }

    @Test
    void aRunWithoutReadsIsNotPrivate() {
        assertThat(privateKeys()).isEmpty();
        assertThat(privateKeys(new StepUse(RUN, WORKFLOW, "load_template", null, "not json"))).isEmpty();
    }
}
