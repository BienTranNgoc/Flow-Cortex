package com.flowcortex.content.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.content.api.ContentDocumentDefinition;
import com.flowcortex.content.api.LocalizedText;
import com.flowcortex.content.document.ContentDocumentService;
import com.flowcortex.content.document.ContentDocumentService.DocumentSummary;
import com.flowcortex.content.document.ContentDocumentService.DraftView;
import com.flowcortex.content.document.ContentRevisions;
import com.flowcortex.content.document.ContentRevisions.RevisionDetail;
import com.flowcortex.content.document.ContentRevisions.RevisionSummary;
import com.flowcortex.content.document.PublishedDocuments.PublishedCopy;
import com.flowcortex.content.media.ContentMediaService;
import com.flowcortex.content.media.ContentMediaService.MediaItem;
import com.flowcortex.content.web.AdminContentDocumentsController.PublishRequest;
import com.flowcortex.content.web.AdminContentDocumentsController.SaveRequest;
import com.flowcortex.content.web.AdminContentMediaController.RegisterRequest;
import com.flowcortex.content.web.AdminContentMediaController.UploadRequest;
import com.flowcortex.content.web.ContentDocumentResponses.ContentSection;
import com.flowcortex.content.web.ContentDocumentResponses.ContentSeoMeta;
import com.flowcortex.content.web.ContentDocumentResponses.DocumentSummaryResponse;
import com.flowcortex.content.web.ContentDocumentResponses.DraftResponse;
import com.flowcortex.content.web.ContentDocumentResponses.PublishedResponse;
import com.flowcortex.content.web.ContentDocumentResponses.RevisionResponse;
import com.flowcortex.content.web.ContentDocumentResponses.RevisionSummaryResponse;
import com.flowcortex.media.api.UploadGrant;
import com.flowcortex.shared.web.PageView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AdminContentControllersTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

    private final ContentDocumentService documents = mock(ContentDocumentService.class);
    private final ContentRevisions revisions = mock(ContentRevisions.class);
    private final ContentMediaService media = mock(ContentMediaService.class);
    private final ContentCaller caller = mock(ContentCaller.class);
    private final AdminContentDocumentsController docController = new AdminContentDocumentsController(
            documents, revisions, caller);
    private final AdminContentMediaController mediaController = new AdminContentMediaController(media, caller);
    private final UUID callerId = UUID.randomUUID();
    private final Jwt jwt = new Jwt("token", NOW, NOW.plusSeconds(60),
            Map.of("alg", "none"), Map.of("sub", callerId.toString()));

    @Test
    void adminDocumentsRoutesDelegateAndMapResponses() {
        ContentDocumentDefinition def = new ContentDocumentDefinition(
                "terms", new LocalizedText("Điều khoản", "Terms"), List.of("richText"), true, 1, 5);
        when(documents.list()).thenReturn(List.of(new DocumentSummary(def, 2, NOW, 1, NOW.minusSeconds(60))));

        List<DocumentSummaryResponse> list = docController.list();

        assertThat(list).hasSize(1);
        assertThat(list.getFirst().slug()).isEqualTo("terms");
        assertThat(list.getFirst().draftVersion()).isEqualTo(2);
        assertThat(list.getFirst().publishedVersion()).isEqualTo(1);
        assertThat(list.getFirst().minSections()).isEqualTo(1);
        assertThat(list.getFirst().maxSections()).isEqualTo(5);

        JsonNode sections = JSON.createArrayNode();
        JsonNode seo = JSON.createObjectNode();
        DraftView view = new DraftView("terms", 2, sections, seo, NOW, "staff@nodi.dev");
        when(documents.draft("terms")).thenReturn(view);

        DraftResponse draft = docController.draft("terms");
        assertThat(draft.slug()).isEqualTo("terms");
        assertThat(draft.version()).isEqualTo(2);
        assertThat(draft.updatedByEmail()).isEqualTo("staff@nodi.dev");

        when(caller.require(jwt)).thenReturn(callerId);
        when(documents.saveDraft("terms", callerId, 2, sections, seo)).thenReturn(view);

        DraftResponse saved = docController.save(jwt, "terms", new SaveRequest(2, sections, seo));
        assertThat(saved.version()).isEqualTo(2);

        PublishedCopy published = new PublishedCopy("terms", 2, NOW, sections, seo);
        when(documents.publish("terms", callerId, 2)).thenReturn(published);

        PublishedResponse pubResp = docController.publish(jwt, "terms", new PublishRequest(2));
        assertThat(pubResp.slug()).isEqualTo("terms");
        assertThat(pubResp.version()).isEqualTo(2);

        UUID revId = UUID.randomUUID();
        when(revisions.page("terms", 0, 20)).thenReturn(
                new PageView<>(List.of(new RevisionSummary(revId, "draft", 1, "staff@nodi.dev", NOW)), 0, 20, 1));

        PageView<RevisionSummaryResponse> revPage = docController.revisions("terms", 0, 20);
        assertThat(revPage.total()).isEqualTo(1);
        assertThat(revPage.items().getFirst().id()).isEqualTo(revId);

        when(revisions.detail("terms", revId)).thenReturn(
                new RevisionDetail(revId, "draft", 1, sections, seo, "staff@nodi.dev", NOW));

        RevisionResponse revDetail = docController.revision("terms", revId.toString());
        assertThat(revDetail.id()).isEqualTo(revId);

        assertThatThrownBy(() -> docController.revision("terms", "not-a-uuid"))
                .isInstanceOfSatisfying(ContentProblemException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.code()).isEqualTo("document-not-found");
                });

        ContentSection sectionSchema = new ContentSection("richText", 1, Map.of("body", Map.of("vi", "a", "en", "b")));
        ContentSeoMeta seoSchema = new ContentSeoMeta(new LocalizedText("a", "b"), new LocalizedText("c", "d"));
        assertThat(sectionSchema.type()).isEqualTo("richText");
        assertThat(seoSchema.title().en()).isEqualTo("b");
    }

    @Test
    void adminMediaRoutesDelegateAndMapResponses() {
        UUID uploadId = UUID.randomUUID();
        UUID mediaId = UUID.randomUUID();
        when(caller.require(jwt)).thenReturn(callerId);

        UploadGrant grant = new UploadGrant(uploadId, "https://put.example", "PUT", Map.of(), NOW.plusSeconds(60), 1024);
        when(media.grant(callerId, "hero.png", 512L)).thenReturn(grant);

        ResponseEntity<UploadGrant> uploadResp = mediaController.requestUpload(jwt, new UploadRequest("hero.png", 512L));
        assertThat(uploadResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(uploadResp.getBody()).isSameAs(grant);

        MediaItem item = new MediaItem(mediaId, "image", "image/png", 512L, "hero.png", "staff@nodi.dev", NOW);
        when(media.register(callerId, uploadId, "hero.png")).thenReturn(item);

        ResponseEntity<ContentMediaResponse> regResp = mediaController.register(jwt,
                new RegisterRequest(uploadId, "hero.png"));
        assertThat(regResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(regResp.getBody()).isNotNull();
        assertThat(regResp.getBody().id()).isEqualTo(mediaId);
        assertThat(regResp.getBody().url()).isEqualTo("/api/v1/content/media/" + mediaId);

        when(media.page("image", 0, 24)).thenReturn(new PageView<>(List.of(item), 0, 24, 1));

        PageView<ContentMediaResponse> list = mediaController.list("image", 0, 24);
        assertThat(list.total()).isEqualTo(1);
        assertThat(list.items().getFirst().fileName()).isEqualTo("hero.png");
    }
}
