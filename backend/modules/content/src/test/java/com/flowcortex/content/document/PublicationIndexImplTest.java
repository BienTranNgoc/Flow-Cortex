package com.flowcortex.content.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.api.PublicationIndex.PublicationRef;
import com.flowcortex.content.api.PublicationIndex.PublicationText;
import com.flowcortex.content.document.PublishedDocuments.PublishedCopy;
import com.flowcortex.content.section.DocumentRegistry;
import com.flowcortex.content.section.RichTextSection;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PublicationIndexImplTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final ContentDocumentDefinition PUBLIC_DOC = new ContentDocumentDefinition(
            "terms", new LocalizedText("Điều khoản", "Terms"), List.of("richText"), true);
    private static final ContentDocumentDefinition PRIVATE_DOC = new ContentDocumentDefinition(
            "about", new LocalizedText("Giới thiệu", "About"), List.of("richText"), false);

    private final DocumentRegistry registry = new DocumentRegistry(
            List.of(PUBLIC_DOC, PRIVATE_DOC), List.of(new RichTextSection()));
    private final ContentRevisionRepository revisions = mock(ContentRevisionRepository.class);
    private final PublishedDocuments published = mock(PublishedDocuments.class);
    private final PublicationIndexImpl index = new PublicationIndexImpl(registry, revisions, published, JSON);

    private static ContentRevision publicationRevision(String slug) {
        UUID author = UUID.randomUUID();
        ContentDocument draft = ContentDocument.newDraft(slug, "[]", "{}", author, NOW);
        return ContentRevision.ofPublication(ContentDocument.newPublication(draft, author, NOW), author, NOW);
    }

    @Test
    void publicationsReturnsEmptyUnlessPublicHistory() {
        assertThat(index.publications("unknown")).isEmpty();
        assertThat(index.publications("about")).isEmpty();

        ContentRevision rev = publicationRevision("terms");
        when(revisions.findBySlugAndKindOrderByCreatedAtDescIdDesc("terms", ContentRevision.PUBLICATION))
                .thenReturn(List.of(rev));

        assertThat(index.publications("terms")).containsExactly(new PublicationRef(rev.id(), NOW));
    }

    @Test
    void publicationReturnsEmptyUnlessPublicHistoryAndFound() {
        UUID missing = UUID.randomUUID();
        assertThat(index.publication("unknown", missing)).isEmpty();
        assertThat(index.publication("about", missing)).isEmpty();
        when(revisions.findByIdAndSlugAndKind(missing, "terms", ContentRevision.PUBLICATION))
                .thenReturn(Optional.empty());
        assertThat(index.publication("terms", missing)).isEmpty();

        ContentRevision rev = publicationRevision("terms");
        when(revisions.findByIdAndSlugAndKind(rev.id(), "terms", ContentRevision.PUBLICATION))
                .thenReturn(Optional.of(rev));

        Optional<PublicationText> found = index.publication("terms", rev.id());

        assertThat(found).isPresent();
        assertThat(found.get().revisionId()).isEqualTo(rev.id());
        assertThat(found.get().publishedAt()).isEqualTo(NOW);
        assertThat(found.get().slug()).isEqualTo("terms");
    }

    @Test
    void liveReturnsEmptyUnlessPublicHistoryAndPublished() {
        assertThat(index.live("unknown")).isEmpty();
        assertThat(index.live("about")).isEmpty();
        when(published.find("terms")).thenReturn(Optional.empty());
        assertThat(index.live("terms")).isEmpty();

        PublishedCopy copy = new PublishedCopy("terms", 2, NOW, JSON.createArrayNode(), JSON.createObjectNode());
        when(published.find("terms")).thenReturn(Optional.of(copy));

        Optional<PublicationText> live = index.live("terms");

        assertThat(live).isPresent();
        assertThat(live.get().revisionId()).isNull();
        assertThat(live.get().publishedAt()).isEqualTo(NOW);
        assertThat(live.get().slug()).isEqualTo("terms");
    }
}
