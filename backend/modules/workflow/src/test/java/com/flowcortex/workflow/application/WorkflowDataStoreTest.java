package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.application.WorkflowDataStore.Change;
import com.flowcortex.workflow.application.WorkflowDataStore.Entry;
import com.flowcortex.workflow.application.WorkflowDataStore.Listing;
import com.flowcortex.workflow.application.WorkflowDataStore.Seed;
import com.flowcortex.workflow.application.WorkflowDataStore.Seen;
import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository.EntrySummary;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowDataStoreTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowDataEntryRepository entries;
    private WorkflowWriteAccess writeAccess;
    private WorkflowDataStore store;

    private final Caller caller = new Caller(UUID.randomUUID(), false);
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        entries = mock(WorkflowDataEntryRepository.class);
        writeAccess = mock(WorkflowWriteAccess.class);
        store = new WorkflowDataStore(entries, writeAccess);
    }

    @Test
    void listAndGetReturnEntriesAndRejectMissingOrCorruptJson() throws Exception {
        WorkflowDataEntry e1 = new WorkflowDataEntry(UUID.randomUUID(), workflowId, "k1", "json", "{\"a\":1}", 7, NOW);
        EntrySummary row = mock(EntrySummary.class);
        when(row.getKey()).thenReturn("k1");
        when(row.getReadableByRunners()).thenReturn(true);
        when(entries.findSummaries(workflowId)).thenReturn(List.of(row));

        Listing listing = store.list(caller, workflowId);
        verify(writeAccess).requireOwned(caller, workflowId);
        assertThat(listing.maxKeys()).isEqualTo(DataStoreRules.MAX_KEYS);
        assertThat(listing.maxValueBytes()).isEqualTo(DataStoreRules.MAX_VALUE_BYTES);
        assertThat(listing.entries()).singleElement().satisfies(s -> {
            assertThat(s.key()).isEqualTo("k1");
            assertThat(s.readableByRunners()).isTrue();
        });

        when(entries.findByWorkflowIdAndKey(workflowId, "k1")).thenReturn(Optional.of(e1));
        Entry fetched = store.get(caller, workflowId, "k1");
        assertThat(fetched.value().get("a").asInt()).isEqualTo(1);

        when(entries.findByWorkflowIdAndKey(workflowId, "missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> store.get(caller, workflowId, "missing")).isInstanceOf(NotFoundException.class);

        WorkflowDataEntry corrupt = new WorkflowDataEntry(UUID.randomUUID(), workflowId, "bad", "json", "{bad", 4, NOW);
        when(entries.findByWorkflowIdAndKey(workflowId, "bad")).thenReturn(Optional.of(corrupt));
        assertThatThrownBy(() -> store.get(caller, workflowId, "bad")).isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void putCreatesReplacesValidatesAndBlocksAdVideo() throws Exception {
        JsonNode value = MAPPER.readTree("{\"x\":true}");

        assertThatThrownBy(() -> store.put(caller, AdVideoWorkflow.ID, "k", value, null))
                .isInstanceOf(ConflictException.class);

        when(entries.findByWorkflowIdAndKey(workflowId, "k1")).thenReturn(Optional.empty());
        when(entries.countByWorkflowId(workflowId)).thenReturn(0L);
        when(entries.save(any(WorkflowDataEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        Entry createdDefault = store.put(caller, workflowId, "k1", value, null);
        verify(writeAccess).lockForWrite(caller, workflowId);
        assertThat(createdDefault.dataType()).isEqualTo("json");
        assertThat(createdDefault.value()).isEqualTo(value);

        WorkflowDataEntry existing = new WorkflowDataEntry(UUID.randomUUID(), workflowId, "k1", "json", "{}", 2, NOW);
        when(entries.findByWorkflowIdAndKey(workflowId, "k1")).thenReturn(Optional.of(existing));
        Entry replaced = store.put(caller, workflowId, "k1", value, "template");
        assertThat(replaced.dataType()).isEqualTo("template");

        assertThatThrownBy(() -> store.put(caller, workflowId, null, value, null))
                .isInstanceOf(UnprocessableEntityException.class);
    }

    private WorkflowDataEntry stored(String key, Instant updatedAt) {
        WorkflowDataEntry entry = new WorkflowDataEntry(UUID.randomUUID(), workflowId, key, "text", "\"old\"", 5,
                updatedAt);
        when(entries.findByWorkflowIdAndKey(workflowId, key)).thenReturn(Optional.of(entry));
        return entry;
    }

    private static Change change(Boolean readable) {
        return new Change(TextNode.valueOf("new"), null, readable);
    }

    @Test
    void aWriteOverWhatTheCallerHasNotSeenIsRefusedAndChangesNothing() {
        when(entries.findByWorkflowIdAndKey(workflowId, "gone")).thenReturn(Optional.empty());
        WorkflowDataEntry entry = stored("k1", NOW);

        assertConflict(() -> store.put(caller, workflowId, "k1", change(null), Seen.at(NOW.minusSeconds(1))),
                "workflow.dataStore.changed");
        assertConflict(() -> store.put(caller, workflowId, "gone", change(null), Seen.at(NOW)),
                "workflow.dataStore.changed");
        assertConflict(() -> store.put(caller, workflowId, "k1", change(null), Seen.at(null)),
                "workflow.dataStore.keyTaken");
        assertConflict(() -> store.delete(caller, workflowId, "k1", Seen.at(NOW.minusSeconds(1))),
                "workflow.dataStore.changed");

        assertThat(entry.getValue()).isEqualTo("\"old\"");
        verify(entries, never()).save(any());
        verify(entries, never()).deleteByWorkflowIdAndKey(any(), any());
    }

    private static void assertConflict(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ConflictException.class, e -> {
            assertThat(e.getCode()).isEqualTo("DATA_STORE_CONFLICT");
            assertThat(e.getDetail().code()).isEqualTo(message);
        });
    }

    @Test
    void aWriteOverWhatTheCallerSawSetsTheMarkAndMovesTheStampEvenWithinOneInstant() {
        Instant future = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS);
        WorkflowDataEntry entry = stored("k1", future);

        Entry marked = store.put(caller, workflowId, "k1", change(true), Seen.at(future));
        Entry kept = store.put(caller, workflowId, "k1", change(null), Seen.at(marked.updatedAt()));

        assertThat(marked.updatedAt()).isEqualTo(future.plus(1, ChronoUnit.MICROS));
        assertThat(kept.updatedAt()).isAfter(marked.updatedAt());
        assertThat(kept.readableByRunners()).isTrue();
        assertThat(entry.getValue()).isEqualTo("\"new\"");
    }

    @Test
    void deletingWhatIsAlreadyGoneIsNoConflict() {
        when(entries.findByWorkflowIdAndKey(workflowId, "gone")).thenReturn(Optional.empty());

        store.delete(caller, workflowId, "gone", Seen.at(NOW));

        verify(entries).deleteByWorkflowIdAndKey(workflowId, "gone");
    }

    @Test
    void deleteAndSeedWorkAsExpected() throws Exception {
        assertThatThrownBy(() -> store.delete(caller, AdVideoWorkflow.ID, "k"))
                .isInstanceOf(ConflictException.class);

        store.delete(caller, workflowId, "k1");
        verify(writeAccess).lockForWrite(caller, workflowId);
        verify(entries).deleteByWorkflowIdAndKey(workflowId, "k1");

        JsonNode v = MAPPER.readTree("{\"ok\":1}");
        when(entries.findByWorkflowIdAndKey(workflowId, "seed_key")).thenReturn(Optional.empty());
        when(entries.countByWorkflowId(workflowId)).thenReturn(0L);
        when(entries.save(any(WorkflowDataEntry.class))).thenAnswer(inv -> inv.getArgument(0));

        store.seed(workflowId, List.of(new Seed("seed_key", "template", v)));
        verify(entries).save(any(WorkflowDataEntry.class));
    }
}
