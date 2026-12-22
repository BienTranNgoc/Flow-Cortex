package com.flowcortex.entity.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.infrastructure.EntityRunStore;
import com.flowcortex.entity.infrastructure.EntityRunStore.CompletedRun;
import com.flowcortex.entity.infrastructure.EntityStore;
import com.flowcortex.entity.infrastructure.EntityStore.EntityRow;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityRunHistoryTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final EntityStore entities = mock(EntityStore.class);
    private final EntityRunStore runs = mock(EntityRunStore.class);
    private final EntityRunHistory history = new EntityRunHistory(entities, runs);

    @Test
    void returnsPageForLiveEntityAndThrowsNotFoundWhenAbsent() {
        UUID spaceId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        EntityRow row = new EntityRow(entityId, spaceId, "brand", "nodi", "Nodi", Map.of(), null, 1,
                UUID.randomUUID(), NOW, NOW);
        PageView<CompletedRun> page = new PageView<>(
                List.of(new CompletedRun(UUID.randomUUID(), UUID.randomUUID(), "WF", 1, NOW)), 0, 20, 1);
        when(entities.findLive(entityId, spaceId)).thenReturn(Optional.of(row));
        when(runs.pageCompleted(entityId, 0, 20)).thenReturn(page);

        assertThat(history.completedRuns(spaceId, entityId, 0, 20)).isSameAs(page);

        UUID missingId = UUID.randomUUID();
        when(entities.findLive(missingId, spaceId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> history.completedRuns(spaceId, missingId, 0, 20))
                .isInstanceOf(NotFoundException.class);
    }
}
