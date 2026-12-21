package com.flowcortex.support.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.support.kb.AdminKbController.ArticleRequest;
import com.flowcortex.support.kb.AdminKbController.GroupOrderRequest;
import com.flowcortex.support.kb.AdminKbController.GroupRequest;
import com.flowcortex.support.kb.KnowledgeBaseService.AdminArticle;
import com.flowcortex.support.kb.KnowledgeBaseService.AdminArticleList;
import com.flowcortex.support.kb.KnowledgeBaseService.AdminGroup;
import com.flowcortex.support.kb.KnowledgeBaseService.ArticleDraft;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class AdminKbControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    private final KnowledgeBaseService kb = mock(KnowledgeBaseService.class);
    private final AdminKbController controller = new AdminKbController(kb);

    @Test
    void groupEndpointsDelegateAndStripNames() {
        UUID groupId = UUID.randomUUID();
        AdminGroup group = new AdminGroup(groupId, "Account", 1, 0L);

        when(kb.adminGroups()).thenReturn(List.of(group));
        when(kb.createGroup("Account")).thenReturn(group);
        when(kb.renameGroup(groupId, "Account")).thenReturn(group);
        when(kb.reorderGroups(List.of(groupId))).thenReturn(List.of(group));

        assertThat(controller.groups()).containsExactly(group);
        ResponseEntity<AdminGroup> created = controller.createGroup(new GroupRequest("  Account  "));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isSameAs(group);
        assertThat(controller.renameGroup(groupId, new GroupRequest(" Account "))).isSameAs(group);
        assertThat(controller.reorderGroups(new GroupOrderRequest(List.of(groupId)))).containsExactly(group);
        ResponseEntity<Void> deleted = controller.deleteGroup(groupId);
        assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(kb).deleteGroup(groupId);
    }

    @Test
    void articleEndpointsDelegateAndStripTitle() {
        UUID groupId = UUID.randomUUID();
        UUID articleId = UUID.randomUUID();
        AdminArticle article = new AdminArticle(articleId, "slug-1", "Title", "Body", "draft", groupId, 1, null, NOW);
        AdminArticleList list = new AdminArticleList(List.of(), 0L);
        ArticleDraft draft = new ArticleDraft(groupId, "slug-1", "Title", "Body", 1);

        when(kb.adminArticles()).thenReturn(list);
        when(kb.adminArticle(articleId)).thenReturn(article);
        when(kb.createArticle(draft)).thenReturn(article);
        when(kb.updateArticle(articleId, draft)).thenReturn(article);
        when(kb.publish(articleId)).thenReturn(article);
        when(kb.archive(articleId)).thenReturn(article);

        ArticleRequest req = new ArticleRequest(groupId, "slug-1", "  Title  ", "Body", 1);
        assertThat(controller.articles()).isSameAs(list);
        assertThat(controller.article(articleId)).isSameAs(article);
        ResponseEntity<AdminArticle> created = controller.createArticle(req);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isSameAs(article);
        assertThat(controller.updateArticle(articleId, req)).isSameAs(article);
        assertThat(controller.publish(articleId)).isSameAs(article);
        assertThat(controller.archive(articleId)).isSameAs(article);
    }
}
