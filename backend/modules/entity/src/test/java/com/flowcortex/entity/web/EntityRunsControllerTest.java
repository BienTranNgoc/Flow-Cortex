package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.application.EntityRunHistory;
import com.flowcortex.entity.infrastructure.EntityRunStore.CompletedRun;
import com.flowcortex.entity.web.EntityCaller.Caller;
import com.flowcortex.entity.web.dto.EntityRunResponse;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.space.api.SpaceAction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class EntityRunsControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final EntityCaller entityCaller = mock(EntityCaller.class);
    private final EntityRunHistory history = mock(EntityRunHistory.class);
    private final EntityRunsController controller = new EntityRunsController(entityCaller, history);

    @Test
    void runsMapsCompletedRunPage() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        Jwt jwt = new Jwt("token", NOW, NOW.plusSeconds(60), Map.of("alg", "none"), Map.of("sub", userId.toString()));
        when(entityCaller.require(jwt, SpaceAction.ENTITY_READ)).thenReturn(new Caller(userId, spaceId));
        when(history.completedRuns(spaceId, entityId, 0, 20)).thenReturn(new PageView<>(
                List.of(new CompletedRun(runId, workflowId, "Ad Video", 3, NOW)), 0, 20, 1));

        ResponseEntity<PageView<EntityRunResponse>> response = controller.runs(jwt, entityId.toString(), 0, 20);

        assertThat(response.getBody().items()).containsExactly(
                new EntityRunResponse(runId, workflowId, "Ad Video", 3, NOW));
    }
}
