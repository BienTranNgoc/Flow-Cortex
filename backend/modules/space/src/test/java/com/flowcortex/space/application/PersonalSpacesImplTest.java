package com.flowcortex.space.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.space.api.SpaceContext;
import com.flowcortex.space.api.SpaceRole;
import com.flowcortex.space.infrastructure.SpaceRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonalSpacesImplTest {

    @Test
    void personalSpaceOfReturnsEnsuredSpaceId() {
        SpaceRepository spaces = mock(SpaceRepository.class);
        UUID ownerId = UUID.randomUUID();
        UUID spaceId = UUID.randomUUID();
        when(spaces.ensurePersonal(ownerId)).thenReturn(new SpaceContext(spaceId, SpaceRole.MANAGER));

        PersonalSpacesImpl service = new PersonalSpacesImpl(spaces);

        assertThat(service.personalSpaceOf(ownerId)).isEqualTo(spaceId);
    }
}
