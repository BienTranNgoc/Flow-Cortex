package com.flowcortex.content.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.content.api.FieldError;
import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.document.ContentDocumentService.DocumentSummary;
import com.flowcortex.content.document.ContentDocumentService.DraftView;
import com.flowcortex.content.document.PublishedDocuments.PublishedCopy;
import com.flowcortex.content.section.DocumentRegistry;
import com.flowcortex.content.section.DocumentValidator;
import com.flowcortex.content.section.PublishCompleteness;
import com.flowcortex.content.section.RichTextSection;
import com.flowcortex.content.web.ContentProblemException;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ContentDocumentServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final ContentDocumentDefinition TERMS = new ContentDocumentDefinition(
            "terms", new LocalizedText("Điều khoản", "Terms"), List.of("richText"), true);
    private static final ContentDocumentDefinition ABOUT = new ContentDocumentDefinition(
            "about", new LocalizedText("Giới thiệu", "About"), List.of("richText"), false);

    private final DocumentRegistry registry = new DocumentRegistry(List.of(TERMS, ABOUT), List.of(new RichTextSection()));
    private final DocumentValidator validator = new DocumentValidator(List.of(new RichTextSection()));
    private final PublishCompleteness completeness = new PublishCompleteness(List.of(new RichTextSection()));
    private final ContentDocumentRepository documents = mock(ContentDocumentRepository.class);
    private final ContentRevisionRepository revisions = mock(ContentRevisionRepository.class);
    private final MediaIds mediaIds = mock(MediaIds.class);
    private final PublishedDocuments published = mock(PublishedDocuments.class);
    private final UserDirectory users = mock(UserDirectory.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final ContentDocumentService service = new ContentDocumentService(registry, validator, completeness,
            documents, revisions, mediaIds, published, users, JSON, Clock.fixed(NOW, ZoneOffset.UTC), txManager);
    private final UUID callerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(mediaIds.existing(any())).thenReturn(Set.of());
        when(users.findEmailsByIds(any())).thenReturn(Map.of(callerId, "editor@nodi.dev"));
    }

    private static ArrayNode validSections(String vi, String en) {
        ObjectNode body = JSON.createObjectNode();
        body.put("vi", vi);
        body.put("en", en);
        ObjectNode data = JSON.createObjectNode();
        data.set("body", body);
        ObjectNode section = JSON.createObjectNode();
        section.put("type", "richText");
        section.put("schemaVersion", 1);
        section.set("data", data);
        return JSON.createArrayNode().add(section);
    }

    private static ObjectNode validSeo(String titleVi, String titleEn) {
        ObjectNode title = JSON.createObjectNode();
        title.put("vi", titleVi);
        title.put("en", titleEn);
        ObjectNode desc = JSON.createObjectNode();
        desc.put("vi", "Mô tả");
        desc.put("en", "Description");
        ObjectNode seo = JSON.createObjectNode();
        seo.set("title", title);
        seo.set("description", desc);
        return seo;
    }

    @Test
    void listMergesDraftAndPublishedRowsInRegistrationOrder() {
        ContentDocument termsDraft = ContentDocument.newDraft("terms", "[]", "{}", callerId, NOW);
        ContentDocument termsLive = ContentDocument.newPublication(termsDraft, callerId, NOW.plusSeconds(60));
        when(documents.findBySlugIn(List.of("terms", "about"))).thenReturn(List.of(termsDraft, termsLive));

        List<DocumentSummary> summaries = service.list();

        assertThat(summaries).hasSize(2);
        assertThat(summaries.get(0).definition()).isEqualTo(TERMS);
        assertThat(summaries.get(0).draftVersion()).isEqualTo(1);
        assertThat(summaries.get(0).draftUpdatedAt()).isEqualTo(NOW);
        assertThat(summaries.get(0).publishedVersion()).isEqualTo(1);
        assertThat(summaries.get(0).publishedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(summaries.get(1).definition()).isEqualTo(ABOUT);
        assertThat(summaries.get(1).draftVersion()).isZero();
        assertThat(summaries.get(1).draftUpdatedAt()).isNull();
        assertThat(summaries.get(1).publishedVersion()).isZero();
        assertThat(summaries.get(1).publishedAt()).isNull();
    }

    @Test
    void draftReturnsEmptySeedWhenNeverSavedAndStoredViewWhenPresent() {
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.empty());

        DraftView empty = service.draft("terms");

        assertThat(empty.slug()).isEqualTo("terms");
        assertThat(empty.version()).isZero();
        assertThat(empty.sections().isArray()).isTrue();
        assertThat(empty.sections()).isEmpty();
        assertThat(empty.seoMeta().path("title").path("vi").stringValue()).isEmpty();
        assertThat(empty.seoMeta().path("description").path("en").stringValue()).isEmpty();
        assertThat(empty.updatedAt()).isNull();
        assertThat(empty.updatedByEmail()).isNull();

        ContentDocument stored = ContentDocument.newDraft("terms", validSections("vi", "en").toString(),
                validSeo("T", "T").toString(), callerId, NOW);
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.of(stored));

        DraftView found = service.draft("terms");

        assertThat(found.version()).isEqualTo(1);
        assertThat(found.updatedAt()).isEqualTo(NOW);
        assertThat(found.updatedByEmail()).isEqualTo("editor@nodi.dev");
    }

    @Test
    void draftRejectsUnregisteredSlug() {
        assertThatThrownBy(() -> service.draft("unknown"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.code()).isEqualTo("document-not-found");
                });
    }

    @Test
    void saveDraftRejectsValidationErrors() {
        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 0, JSON.createObjectNode(), validSeo("T", "T")))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.code()).isEqualTo("document-invalid");
                    assertThat(e.fieldErrors()).containsEntry("sections", FieldError.MALFORMED);
                });
    }

    @Test
    void saveDraftCreatesFirstDraftWhenVersionIsZeroAndRejectsNonZeroVersion() {
        JsonNode sections = validSections("xin chào", "hello");
        JsonNode seo = validSeo("T", "T");
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 2, sections, seo))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("version-conflict");
                    assertThat(e.properties()).containsEntry("currentVersion", 0);
                });

        DraftView created = service.saveDraft("terms", callerId, 0, sections, seo);

        assertThat(created.slug()).isEqualTo("terms");
        assertThat(created.version()).isEqualTo(1);
        assertThat(created.updatedByEmail()).isEqualTo("editor@nodi.dev");
        verify(documents).persist(any(ContentDocument.class));
        verify(revisions, never()).save(any());
    }

    @Test
    void saveDraftSnapshotsAndReplacesExistingDraftOrRejectsStaleVersion() {
        JsonNode oldSections = validSections("cũ", "old");
        JsonNode newSections = validSections("mới", "new");
        JsonNode seo = validSeo("T", "T");
        ContentDocument existing = ContentDocument.newDraft("terms", oldSections.toString(), seo.toString(),
                callerId, NOW.minusSeconds(30));
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 0, newSections, seo))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("version-conflict");
                    assertThat(e.properties()).containsEntry("currentVersion", 1);
                });

        DraftView updated = service.saveDraft("terms", callerId, 1, newSections, seo);

        assertThat(updated.sections()).isEqualTo(newSections);
        verify(revisions).save(any(ContentRevision.class));
        verify(documents).flush();
    }

    @Test
    void saveDraftTranslatesOptimisticLockAndSlugStatusConstraintIntoVersionConflict() {
        JsonNode sections = validSections("a", "b");
        JsonNode seo = validSeo("T", "T");
        ContentDocument existing = ContentDocument.newDraft("terms", sections.toString(), seo.toString(),
                callerId, NOW);
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.of(existing));
        doThrow(new OptimisticLockingFailureException("stale")).when(documents).flush();

        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 1, sections, seo))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("version-conflict");
                    assertThat(e.properties()).containsEntry("currentVersion", 1);
                });

        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.empty());
        RuntimeException root = new RuntimeException("duplicate key violates uq_content_document_slug_status");
        RuntimeException mid = new RuntimeException((String) null, root);
        doThrow(new DataIntegrityViolationException("constraint", mid)).when(documents).persist(any());

        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 0, sections, seo))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("version-conflict");
                    assertThat(e.properties()).containsEntry("currentVersion", 0);
                });

        DataIntegrityViolationException other = new DataIntegrityViolationException("other_constraint");
        when(documents.findBySlugAndStatus("terms", ContentDocument.DRAFT)).thenReturn(Optional.empty());
        doThrow(other).when(documents).persist(any());

        assertThatThrownBy(() -> service.saveDraft("terms", callerId, 0, sections, seo)).isSameAs(other);
    }

    @Test
    void publishCreatesAndRepublishesAndRejectsMissingStaleOrIncompleteDraft() {
        when(documents.findForUpdate("terms", ContentDocument.DRAFT)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.publish("terms", callerId, 1))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("nothing-to-publish");
                });

        ContentDocument incomplete = ContentDocument.newDraft("terms", validSections("", "en").toString(),
                validSeo("T", "T").toString(), callerId, NOW);
        when(documents.findForUpdate("terms", ContentDocument.DRAFT)).thenReturn(Optional.of(incomplete));

        assertThatThrownBy(() -> service.publish("terms", callerId, 2))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.code()).isEqualTo("version-conflict");
                    assertThat(e.properties()).containsEntry("currentVersion", 1);
                });

        assertThatThrownBy(() -> service.publish("terms", callerId, 1))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.code()).isEqualTo("document-incomplete");
                    assertThat(e.properties()).containsEntry("fields", List.of("sections[0].data.body.vi"));
                });

        ContentDocument complete = ContentDocument.newDraft("terms", validSections("vi", "en").toString(),
                validSeo("T", "T").toString(), callerId, NOW);
        when(documents.findForUpdate("terms", ContentDocument.DRAFT)).thenReturn(Optional.of(complete));
        when(documents.findForUpdate("terms", ContentDocument.PUBLISHED)).thenReturn(Optional.empty());

        PublishedCopy first = service.publish("terms", callerId, 1);

        assertThat(first.slug()).isEqualTo("terms");
        assertThat(first.version()).isEqualTo(1);
        assertThat(first.publishedAt()).isEqualTo(NOW);
        verify(documents).persist(any(ContentDocument.class));
        verify(revisions).save(any(ContentRevision.class));
        verify(published).invalidateAfterCommit("terms");

        ContentDocument live = ContentDocument.newPublication(complete, callerId, NOW.minusSeconds(10));
        when(documents.findForUpdate("terms", ContentDocument.PUBLISHED)).thenReturn(Optional.of(live));
        doAnswer(inv -> null).when(documents).flush();

        PublishedCopy republished = service.publish("terms", callerId, 1);

        assertThat(republished.publishedAt()).isEqualTo(NOW);
        verify(documents).flush();
    }

    @Test
    void publishedReturnsLiveCopyOrThrowsNotFound() {
        PublishedCopy copy = new PublishedCopy("terms", 1, NOW, JSON.createArrayNode(), JSON.createObjectNode());
        when(published.find("terms")).thenReturn(Optional.of(copy));
        when(published.find("about")).thenReturn(Optional.empty());

        assertThat(service.published("terms")).isSameAs(copy);
        assertThatThrownBy(() -> service.published("about"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));
        assertThatThrownBy(() -> service.published("missing"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));
    }

    @Test
    void entitiesExposeLifecycleAndAccessors() {
        ContentDocument blankDoc = new ContentDocument();
        assertThat(blankDoc.id()).isNull();

        ContentDocument draft = ContentDocument.newDraft("terms", "[]", "{}", callerId, NOW);
        assertThat(draft.id()).isNotNull();
        assertThat(draft.status()).isEqualTo(ContentDocument.DRAFT);
        assertThat(draft.publishedAt()).isNull();

        ContentRevision blankRev = new ContentRevision();
        assertThat(blankRev.getId()).isNull();
        assertThat(blankRev.isNew()).isTrue();

        ContentRevision rev = ContentRevision.ofDraft(draft, NOW);
        assertThat(rev.getId()).isEqualTo(rev.id());
        assertThat(rev.kind()).isEqualTo(ContentRevision.DRAFT);
        assertThat(rev.version()).isEqualTo(1);
        assertThat(rev.sections()).isEqualTo("[]");
        assertThat(rev.seoMeta()).isEqualTo("{}");
        assertThat(rev.authorId()).isEqualTo(callerId);
        assertThat(rev.createdAt()).isEqualTo(NOW);
        assertThat(rev.isNew()).isTrue();
        rev.markStored();
        assertThat(rev.isNew()).isFalse();
    }
}
