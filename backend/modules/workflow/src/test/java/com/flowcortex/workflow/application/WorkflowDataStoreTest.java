package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowcortex.shared.web.ConflictException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.AdVideoWorkflow;
import com.flowcortex.workflow.application.WorkflowDataStore.Entry;
import com.flowcortex.workflow.application.WorkflowDataStore.Listing;
import com.flowcortex.workflow.application.WorkflowDataStore.Seed;
import com.flowcortex.workflow.domain.WorkflowDataEntry;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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
        when(entries.findByWorkflowIdOrderByUpdatedAtDesc(workflowId)).thenReturn(List.of(e1));

        Listing listing = store.list(caller, workflowId);
        verify(writeAccess).requireOwned(caller, workflowId);
        assertThat(listing.maxKeys()).isEqualTo(DataStoreRules.MAX_KEYS);
        assertThat(listing.maxValueBytes()).isEqualTo(DataStoreRules.MAX_VALUE_BYTES);
        assertThat(listing.entries()).singleElement().satisfies(s -> assertThat(s.key()).isEqualTo("k1"));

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
