package com.flowcortex.entity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.shared.web.NotFoundException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityIdsTest {

    @Test
    void parsesValidUuidAndTurnsMalformedIntoNotFound() {
        UUID id = UUID.randomUUID();
        assertThat(EntityIds.parse(id.toString())).isEqualTo(id);
        assertThatThrownBy(() -> EntityIds.parse("not-a-uuid")).isInstanceOf(NotFoundException.class);
    }
}
