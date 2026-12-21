package com.flowcortex.content.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.document.ContentRevisions.PublicationDetail;
import com.flowcortex.content.document.ContentRevisions.PublicationSummary;
import com.flowcortex.content.document.ContentRevisions.RevisionDetail;
import com.flowcortex.content.document.ContentRevisions.RevisionSummary;
import com.flowcortex.content.section.DocumentRegistry;
import com.flowcortex.content.section.RichTextSection;
import com.flowcortex.content.web.ContentProblemException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

class ContentRevisionsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final ContentDocumentDefinition PUBLIC_DOC = new ContentDocumentDefinition(
            "terms", new LocalizedText("Điều khoản", "Terms"), List.of("richText"), true);
    private static final ContentDocumentDefinition PRIVATE_DOC = new ContentDocumentDefinition(
            "about", new LocalizedText("Giới thiệu", "About"), List.of("richText"), false);

    private final DocumentRegistry registry = new DocumentRegistry(
            List.of(PUBLIC_DOC, PRIVATE_DOC), List.of(new RichTextSection()));
    private final ContentRevisionRepository repository = mock(ContentRevisionRepository.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final ContentRevisions revisions = new ContentRevisions(registry, repository, users, JSON);

    private static ContentRevision publicationRevision(String slug, UUID authorId) {
        ContentDocument draft = ContentDocument.newDraft(slug, "[]", "{}", authorId, NOW);
        return ContentRevision.ofPublication(ContentDocument.newPublication(draft, authorId, NOW), authorId, NOW);
    }

    @Test
    void pageReturnsSummariesWithAuthorEmailsAndRejectsUnregisteredSlug() {
        UUID authorId = UUID.randomUUID();
        ContentRevision rev = publicationRevision("terms", authorId);
        when(repository.findBySlugOrderByCreatedAtDescIdDesc("terms", PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(rev), PageRequest.of(0, 10), 1));
        when(users.findEmailsByIds(Set.of(authorId))).thenReturn(Map.of(authorId, "staff@nodi.dev"));

        PageView<RevisionSummary> page = revisions.page("terms", 0, 10);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).containsExactly(
                new RevisionSummary(rev.id(), ContentRevision.PUBLICATION, 1, "staff@nodi.dev", NOW));

        assertThatThrownBy(() -> revisions.page("unknown", 0, 10))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void detailReturnsRevisionOrNotFound() {
        UUID authorId = UUID.randomUUID();
        ContentRevision rev = publicationRevision("terms", authorId);
        when(repository.findByIdAndSlug(rev.id(), "terms")).thenReturn(Optional.of(rev));
        when(users.findEmailsByIds(List.of(authorId))).thenReturn(Map.of(authorId, "staff@nodi.dev"));

        RevisionDetail detail = revisions.detail("terms", rev.id());

        assertThat(detail.id()).isEqualTo(rev.id());
        assertThat(detail.kind()).isEqualTo(ContentRevision.PUBLICATION);
        assertThat(detail.version()).isEqualTo(1);
        assertThat(detail.sections().isArray()).isTrue();
        assertThat(detail.seoMeta().isObject()).isTrue();
        assertThat(detail.authorEmail()).isEqualTo("staff@nodi.dev");
        assertThat(detail.createdAt()).isEqualTo(NOW);

        UUID missing = UUID.randomUUID();
        when(repository.findByIdAndSlug(missing, "terms")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> revisions.detail("terms", missing))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));
    }

    @Test
    void publicPageReturnsEmptyWhenNotPublicHistoryAndPublicationsOtherwise() {
        assertThat(revisions.publicPage("unknown", 0, 20)).isEqualTo(new PageView<>(List.of(), 0, 20, 0));
        assertThat(revisions.publicPage("about", 0, 20)).isEqualTo(new PageView<>(List.of(), 0, 20, 0));

        ContentRevision rev = publicationRevision("terms", UUID.randomUUID());
        when(repository.findBySlugAndKindOrderByCreatedAtDescIdDesc("terms", ContentRevision.PUBLICATION,
                PageRequest.of(0, 20))).thenReturn(new PageImpl<>(List.of(rev), PageRequest.of(0, 20), 1));

        PageView<PublicationSummary> page = revisions.publicPage("terms", 0, 20);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).containsExactly(new PublicationSummary(rev.id(), NOW));
    }

    @Test
    void publicDetailRejectsNonPublicHistoryAndMissingAndReturnsPublication() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> revisions.publicDetail("unknown", id))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));
        assertThatThrownBy(() -> revisions.publicDetail("about", id))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));

        when(repository.findByIdAndSlugAndKind(id, "terms", ContentRevision.PUBLICATION)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> revisions.publicDetail("terms", id))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));

        ContentRevision rev = publicationRevision("terms", UUID.randomUUID());
        when(repository.findByIdAndSlugAndKind(rev.id(), "terms", ContentRevision.PUBLICATION))
                .thenReturn(Optional.of(rev));

        PublicationDetail detail = revisions.publicDetail("terms", rev.id());

        assertThat(detail.revisionId()).isEqualTo(rev.id());
        assertThat(detail.publishedAt()).isEqualTo(NOW);
        assertThat(detail.slug()).isEqualTo("terms");
        assertThat(detail.sections().isArray()).isTrue();
        assertThat(detail.seoMeta().isObject()).isTrue();
    }
}
