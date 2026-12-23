package com.flowcortex.workflow.application;

import com.flowcortex.workflow.infrastructure.RunDataStoreUseStore;
import com.flowcortex.workflow.infrastructure.RunDataStoreUseStore.StepUse;
import com.flowcortex.workflow.infrastructure.WorkflowDataEntryRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Says which runs read a data-store entry that is not marked readable by runners right now. What the run made of the
 * value is not looked at, since a value can be reworded, translated or drawn.
 */
@Component
class PrivateEntryGuard {

    private record Place(UUID workflowId, String key) {
    }

    private final RunDataStoreUseStore uses;
    private final WorkflowDataEntryRepository entries;

    PrivateEntryGuard(RunDataStoreUseStore uses, WorkflowDataEntryRepository entries) {
        this.uses = uses;
        this.entries = entries;
    }

    /** The key of the first unmarked, or since deleted, entry each of the runs read; a run that read none is left out. */
    Map<UUID, String> privateKeys(Collection<UUID> runIds) {
        List<StepUse> reads = uses.findReads(runIds);
        if (reads.isEmpty()) {
            return Map.of();
        }
        Set<Place> marked = entries.findMarkedKeys(reads.stream().map(StepUse::workflowId).collect(Collectors.toSet()))
                .stream().map(entry -> new Place(entry.getWorkflowId(), entry.getKey())).collect(Collectors.toSet());
        Map<UUID, String> keys = new HashMap<>();
        for (StepUse read : reads) {
            keysOf(read).filter(key -> !marked.contains(new Place(read.workflowId(), key)))
                    .forEach(key -> keys.putIfAbsent(read.rootRunId(), key));
        }
        return keys;
    }

    /** A {@code load_template} step whose input is itself an entry reads two. */
    private static Stream<String> keysOf(StepUse read) {
        Optional<String> template = LoadTemplateStepExecutor.TYPE.equals(read.type())
                ? TemplateLoad.keyOf(read.input()) : Optional.empty();
        return Stream.concat(DataStoreReferences.keyOf(read.inputRef()).stream(), template.stream());
    }
}
