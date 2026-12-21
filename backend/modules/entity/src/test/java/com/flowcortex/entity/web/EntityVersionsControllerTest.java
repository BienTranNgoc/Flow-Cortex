package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.application.EntityVersionService;
import com.flowcortex.entity.application.EntityVersionService.DroppedPart;
import com.flowcortex.entity.application.EntityVersionService.RestoreResult;
import com.flowcortex.entity.application.EntityVersionService.VersionDetail;
import com.flowcortex.entity.application.EntityVersionService.VersionItem;
import com.flowcortex.entity.application.EntityView;
import com.flowcortex.entity.domain.EntityChanges.Change;
import com.flowcortex.entity.web.EntityCaller.Caller;
import com.flowcortex.entity.web.dto.EntityRestoreResponse;
import com.flowcortex.entity.web.dto.EntityVersionDetailResponse;
import com.flowcortex.entity.web.dto.EntityVersionResponse;
import com.flowcortex.entity.web.dto.RestoreEntityRequest;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.space.api.SpaceAction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class EntityVersionsControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final EntityCaller entityCaller = mock(EntityCaller.class);
    private final EntityVersionService service = mock(EntityVersionService.class);
    private final EntityVersionsController controller = new EntityVersionsController(entityCaller, service);

    @Test
    void listGetAndRestoreMapResponses() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        UUID entityId = UUID.randomUUID();
        Jwt jwt = new Jwt("token", NOW, NOW.plusSeconds(60), Map.of("alg", "none"), Map.of("sub", userId.toString()));
        Caller caller = new Caller(userId, spaceId);
        when(entityCaller.require(jwt, SpaceAction.ENTITY_READ)).thenReturn(caller);
        when(entityCaller.require(jwt, SpaceAction.ENTITY_WRITE)).thenReturn(caller);

        VersionItem item = new VersionItem(2, NOW, true, List.of(Change.restored(1)), 3);
        when(service.list(spaceId, entityId, 0, 20)).thenReturn(new PageView<>(List.of(item), 0, 20, 1));
        ResponseEntity<PageView<EntityVersionResponse>> listed = controller.list(jwt, entityId.toString(), 0, 20);
        assertThat(listed.getBody().items()).hasSize(1);
        assertThat(listed.getBody().items().getFirst().changes().getFirst().from()).isEqualTo(1);

        EntityView view = new EntityView(entityId, "brand", "nodi", "Nodi", Map.of(), null, List.of(), List.of(), 2,
                NOW, NOW);
        when(service.read(spaceId, entityId, 2)).thenReturn(new VersionDetail(2, NOW, true, view));
        ResponseEntity<EntityVersionDetailResponse> detail = controller.get(jwt, entityId.toString(), 2);
        assertThat(detail.getBody().version()).isEqualTo(2);
        assertThat(detail.getBody().entity().id()).isEqualTo(entityId);

        UUID droppedAsset = UUID.randomUUID();
        when(service.restore(spaceId, entityId, 1, 2))
                .thenReturn(new RestoreResult(view, List.of(new DroppedPart(droppedAsset, "logo", "Old"))));
        ResponseEntity<EntityRestoreResponse> restored = controller.restore(jwt, entityId.toString(), 1,
                new RestoreEntityRequest(2));
        assertThat(restored.getBody().droppedParts()).hasSize(1);
        assertThat(restored.getBody().droppedParts().getFirst().assetId()).isEqualTo(droppedAsset);
    }
}
