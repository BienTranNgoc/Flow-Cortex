package com.flowcortex.entity.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.entity.application.EntityService.EntityPatch;
import com.flowcortex.entity.domain.PartInput;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EntityWebDtoTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void categoryEditDistinguishesAbsentNullAndString() {
        UpdateEntityRequest absent = JSON.readValue("{\"baseVersion\":1}", UpdateEntityRequest.class);
        EntityPatch absentPatch = absent.toPatch();
        assertThat(absent.categoryLabel()).isNull();
        assertThat(absentPatch.categoryGiven()).isFalse();
        assertThat(absentPatch.categoryLabel()).isNull();

        UpdateEntityRequest cleared = JSON.readValue("{\"baseVersion\":1,\"categoryLabel\":null}",
                UpdateEntityRequest.class);
        EntityPatch clearedPatch = cleared.toPatch();
        assertThat(cleared.categoryLabel()).isEqualTo(new CategoryEdit(null));
        assertThat(clearedPatch.categoryGiven()).isTrue();
        assertThat(clearedPatch.categoryLabel()).isNull();

        UpdateEntityRequest set = JSON.readValue("{\"baseVersion\":1,\"categoryLabel\":\"Drinks\"}",
                UpdateEntityRequest.class);
        EntityPatch setPatch = set.toPatch();
        assertThat(setPatch.categoryGiven()).isTrue();
        assertThat(setPatch.categoryLabel()).isEqualTo("Drinks");
    }

    @Test
    void entityPartRequestHandlesNullListAndNullElements() {
        assertThat(EntityPartRequest.toInputs(null)).isNull();

        UUID assetId = UUID.randomUUID();
        List<PartInput> converted = EntityPartRequest.toInputs(
                Arrays.asList(new EntityPartRequest(assetId, "logo", "Main"), null));
        assertThat(converted).containsExactly(new PartInput(assetId, "logo", "Main"), null);
    }
}
