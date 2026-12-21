package com.flowcortex.content.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.document.ContentDocumentService;
import com.flowcortex.content.document.ContentRevisions;
import com.flowcortex.content.document.ContentRevisions.PublicationDetail;
import com.flowcortex.content.document.ContentRevisions.PublicationSummary;
import com.flowcortex.content.document.PublishedDocuments.PublishedCopy;
import com.flowcortex.content.legal.LegalIndexResolver;
import com.flowcortex.content.legal.LegalIndexResolver.Resolution;
import com.flowcortex.content.legal.LegalIndexResolver.ResolvedEntry;
import com.flowcortex.content.legal.UnresolvedLegalItems;
import com.flowcortex.content.media.ContentMediaService;
import com.flowcortex.content.web.ContentDocumentResponses.PublicationResponse;
import com.flowcortex.content.web.ContentDocumentResponses.PublicationSummaryResponse;
import com.flowcortex.content.web.ContentDocumentResponses.PublishedResponse;
import com.flowcortex.content.web.PublicLegalIndexController.LegalIndexResponse;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.shared.web.PageView;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PublicContentControllersTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    @Test
    void publicDocumentsRoutesReturnCacheableResponsesAndRejectMalformedIds() {
        ContentDocumentService documents = mock(ContentDocumentService.class);
        ContentRevisions revisions = mock(ContentRevisions.class);
        PublicContentDocumentsController controller = new PublicContentDocumentsController(documents, revisions);

        JsonNode sections = JSON.createArrayNode();
        JsonNode seo = JSON.createObjectNode();
        when(documents.published("terms")).thenReturn(new PublishedCopy("terms", 3, NOW, sections, seo));

        ResponseEntity<PublishedResponse> pub = controller.published("terms");
        assertThat(pub.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo(PublicContentDocumentsController.CACHE_CONTROL);
        assertThat(pub.getBody()).isNotNull();
        assertThat(pub.getBody().version()).isEqualTo(3);

        UUID revId = UUID.randomUUID();
        when(revisions.publicPage("terms", 0, 20))
                .thenReturn(new PageView<>(List.of(new PublicationSummary(revId, NOW)), 0, 20, 1));

        ResponseEntity<PageView<PublicationSummaryResponse>> history = controller.history("terms", 0, 20);
        assertThat(history.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo(PublicContentDocumentsController.CACHE_CONTROL);
        assertThat(history.getBody()).isNotNull();
        assertThat(history.getBody().items().getFirst().revisionId()).isEqualTo(revId);

        when(revisions.publicDetail("terms", revId))
                .thenReturn(new PublicationDetail(revId, NOW, "terms", sections, seo));

        ResponseEntity<PublicationResponse> detail = controller.publication("terms", revId.toString());
        assertThat(detail.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo(PublicContentDocumentsController.CACHE_CONTROL);
        assertThat(detail.getBody()).isNotNull();
        assertThat(detail.getBody().slug()).isEqualTo("terms");

        assertThatThrownBy(() -> controller.publication("terms", "bad-id"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> assertThat(e.code()).isEqualTo("document-not-found"));
    }

    @Test
    void publicMediaRedirectsWithCacheControlAndRejectsMalformedId() {
        ContentMediaService media = mock(ContentMediaService.class);
        PublicContentMediaController controller = new PublicContentMediaController(media);
        UUID id = UUID.randomUUID();
        when(media.download(id)).thenReturn(new MediaDownload("https://cdn.example/file.png", NOW.plusSeconds(600)));

        ResponseEntity<Void> response = controller.redirect(id.toString());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isEqualTo(URI.create("https://cdn.example/file.png"));
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo(PublicContentMediaController.CACHE_CONTROL);

        assertThatThrownBy(() -> controller.redirect("not-a-uuid"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.code()).isEqualTo("media-not-found");
                });
    }

    @Test
    void publicLegalIndexResolvesItemsAndThrottlesUnresolvedWarnings() {
        LegalIndexResolver resolver = mock(LegalIndexResolver.class);
        UnresolvedLegalItems unresolved = mock(UnresolvedLegalItems.class);
        PublicLegalIndexController controller = new PublicLegalIndexController(resolver, unresolved);

        ResolvedEntry entry = new ResolvedEntry("legal-privacy", "/legal/privacy",
                new LocalizedText("Bảo mật", "Privacy"));
        when(resolver.resolve()).thenReturn(new Resolution(List.of(entry), List.of("legal-terms", "legal-pricing")));
        when(unresolved.shouldWarn("legal-terms")).thenReturn(true);
        when(unresolved.shouldWarn("legal-pricing")).thenReturn(false);

        ResponseEntity<LegalIndexResponse> response = controller.legalIndex();

        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .isEqualTo(PublicContentDocumentsController.CACHE_CONTROL);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().items()).hasSize(1);
        assertThat(response.getBody().items().getFirst().slug()).isEqualTo("legal-privacy");
        assertThat(response.getBody().items().getFirst().path()).isEqualTo("/legal/privacy");
        assertThat(response.getBody().items().getFirst().label().en()).isEqualTo("Privacy");
        verify(unresolved).shouldWarn("legal-terms");
        verify(unresolved).shouldWarn("legal-pricing");
    }
}
