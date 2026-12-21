package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.entity.application.EntitySuggestionService;
import com.flowcortex.entity.application.EntitySuggestionService.Counts;
import com.flowcortex.entity.web.EntityCaller.Caller;
import com.flowcortex.entity.web.dto.EntitySuggestionResponse;
import com.flowcortex.entity.web.dto.EntityTagSuggestionResponse;
import com.flowcortex.space.api.SpaceAction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;

class EntitySuggestionsControllerTest {

    private final EntityCaller entityCaller = mock(EntityCaller.class);
    private final EntitySuggestionService service = mock(EntitySuggestionService.class);
    private final EntitySuggestionsController controller = new EntitySuggestionsController(entityCaller, service);

    @Test
    void tagsCategoriesAndLabelsMapCounts() {
        UUID userId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("sub", userId.toString()));
        when(entityCaller.require(jwt, SpaceAction.ENTITY_READ)).thenReturn(new Caller(userId, spaceId));

        when(service.tags(spaceId, "sa", 10)).thenReturn(List.of(new Counts("Sale", 3)));
        ResponseEntity<EntityTagSuggestionResponse> tags = controller.tags(jwt, "sa", 10);
        assertThat(tags.getBody().items()).hasSize(1);
        assertThat(tags.getBody().items().getFirst().tag()).isEqualTo("Sale");

        when(service.categories(spaceId, "dr", 50)).thenReturn(List.of(new Counts("Drinks", 2)));
        ResponseEntity<EntitySuggestionResponse> categories = controller.categories(jwt, "dr", 50);
        assertThat(categories.getBody().items().getFirst().label()).isEqualTo("Drinks");

        when(service.labels(spaceId, "logo", "ma", 8)).thenReturn(List.of(new Counts("Main", 5)));
        ResponseEntity<EntitySuggestionResponse> labels = controller.labels(jwt, "logo", "ma", 8);
        assertThat(labels.getBody().items().getFirst().count()).isEqualTo(5L);
    }
}
