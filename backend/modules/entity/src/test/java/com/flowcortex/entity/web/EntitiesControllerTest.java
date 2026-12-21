package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.asset.api.SpaceAssetSummary;
import com.flowcortex.entity.application.EntityService;
import com.flowcortex.entity.application.EntityService.EntityPage;
import com.flowcortex.entity.application.EntityService.EntityQuery;
import com.flowcortex.entity.application.EntityView;
import com.flowcortex.entity.application.EntityView.PartView;
import com.flowcortex.entity.web.EntityCaller.Caller;
import com.flowcortex.entity.web.dto.CategoryEdit;
import com.flowcortex.entity.web.dto.CreateEntityRequest;
import com.flowcortex.entity.web.dto.EntityListResponse;
import com.flowcortex.entity.web.dto.EntityPartRequest;
import com.flowcortex.entity.web.dto.EntityResponse;
import com.flowcortex.entity.web.dto.UpdateEntityRequest;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.space.api.SpaceAction;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class EntitiesControllerTest {

    private static final Instant NOW = Instant.parse("2026-11-20T08:00:00Z");

    private final EntityCaller entityCaller = mock(EntityCaller.class);
    private final EntityService service = mock(EntityService.class);
    private final EntitiesController controller = new EntitiesController(entityCaller, service);

    private final UUID userId = UUID.randomUUID();
    private final UUID spaceId = UUID.randomUUID();
    private final UUID entityId = UUID.randomUUID();
    private final Jwt jwt = new Jwt("token", NOW, NOW.plusSeconds(60),
            Map.of("alg", "none"), Map.of("sub", userId.toString()));

    private EntityView view() {
        SpaceAssetSummary asset = new SpaceAssetSummary(UUID.randomUUID(), "image", "Logo", "image/png");
        PartView part = new PartView(UUID.randomUUID(), "logo", "Main", 0, asset);
        return new EntityView(entityId, "brand", "nodi", "Nodi", Map.of("tagline", "Warm"), "Drinks",
                List.of("Sale"), List.of(part), 1, NOW, NOW);
    }

    @Test
    void listCreateGetUpdateAndDeleteDelegateToService() {
        Caller caller = new Caller(userId, spaceId);
        when(entityCaller.require(jwt, SpaceAction.ENTITY_READ)).thenReturn(caller);
        when(entityCaller.require(jwt, SpaceAction.ENTITY_WRITE)).thenReturn(caller);

        EntityView entity = view();
        EntityPage page = new EntityPage(new PageView<>(List.of(entity), 0, 20, 1),
                Map.of("brand", 1L, "product", 0L, "character", 0L, "voice", 0L));
        when(service.list(spaceId, new EntityQuery("brand", "nodi", "sale", "drinks"), 0, 20)).thenReturn(page);
        ResponseEntity<EntityListResponse> listed = controller.list(jwt, 0, 20, "brand", "nodi", "sale", "drinks");
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody().items()).hasSize(1);
        assertThat(listed.getBody().counts().brand()).isEqualTo(1L);

        CreateEntityRequest createReq = new CreateEntityRequest("brand", "Nodi", "nodi", Map.of(),
                List.of(new EntityPartRequest(UUID.randomUUID(), "logo", "Main")), List.of("Sale"), "Drinks");
        when(service.create(eq(userId), eq(spaceId), any())).thenReturn(entity);
        ResponseEntity<EntityResponse> created = controller.create(jwt, createReq);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/entities/" + entityId));

        when(service.get(spaceId, entityId)).thenReturn(entity);
        assertThat(controller.get(jwt, entityId.toString()).getBody().id()).isEqualTo(entityId);

        UpdateEntityRequest updateReq = new UpdateEntityRequest(1, "brand", "Nodi 2", null, null, null, null,
                new CategoryEdit("Food"));
        when(service.update(eq(spaceId), eq(entityId), any())).thenReturn(entity);
        assertThat(controller.update(jwt, entityId.toString(), updateReq).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Void> deleted = controller.delete(jwt, entityId.toString());
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).delete(userId, spaceId, entityId);
    }
}
