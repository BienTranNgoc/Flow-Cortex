package com.flowcortex.content.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.content.media.ContentMediaRepository;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DocumentInfrastructureTest {

    @Test
    void mediaIdsSkipsQueryWhenEmptyAndReturnsFoundSetOtherwise() {
        ContentMediaRepository repository = mock(ContentMediaRepository.class);
        MediaIds mediaIds = new MediaIds(repository);

        assertThat(mediaIds.existing(List.of())).isEmpty();
        verifyNoInteractions(repository);

        UUID id = UUID.randomUUID();
        when(repository.findExistingIds(List.of(id))).thenReturn(List.of(id));

        assertThat(mediaIds.existing(List.of(id))).containsExactly(id);
    }

    @Test
    void contentDocumentInsertsPersistsAndFlushes() throws Exception {
        EntityManager entityManager = mock(EntityManager.class);
        ContentDocumentInsertsImpl inserts = new ContentDocumentInsertsImpl();
        Field field = ContentDocumentInsertsImpl.class.getDeclaredField("entityManager");
        field.setAccessible(true);
        field.set(inserts, entityManager);

        ContentDocument doc = ContentDocument.newDraft("terms", "[]", "{}", UUID.randomUUID(), Instant.now());
        inserts.persist(doc);

        verify(entityManager).persist(doc);
        verify(entityManager).flush();
    }
}
