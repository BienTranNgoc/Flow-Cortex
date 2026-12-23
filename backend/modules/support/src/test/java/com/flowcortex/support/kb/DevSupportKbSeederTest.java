package com.flowcortex.support.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.support.kb.KnowledgeBaseService.AdminArticle;
import com.flowcortex.support.kb.KnowledgeBaseService.AdminGroup;
import com.flowcortex.support.kb.KnowledgeBaseService.ArticleDraft;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DevSupportKbSeederTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");

    @Test
    void seedsFourStarterArticlesAndPublishesThemOnFreshDatabase() {
        KnowledgeBaseService knowledgeBase = mock(KnowledgeBaseService.class);
        TopicGroupRepository groups = mock(TopicGroupRepository.class);
        ArticleRepository articles = mock(ArticleRepository.class);

        when(groups.findAllByOrderByPositionAscNameAsc()).thenReturn(List.of());
        when(articles.findByFeaturedPositionNotNull()).thenReturn(List.of());
        when(articles.existsBySlug(any())).thenReturn(false);
        when(knowledgeBase.createGroup(any())).thenAnswer(inv ->
                new AdminGroup(UUID.randomUUID(), inv.getArgument(0), 1, 0));
        when(knowledgeBase.createArticle(any())).thenAnswer(inv -> {
            ArticleDraft draft = inv.getArgument(0);
            return new AdminArticle(UUID.randomUUID(), draft.slug(), draft.title(), draft.body(),
                    Article.DRAFT, draft.groupId(), draft.featuredPosition(), null, NOW);
        });

        DevSupportKbSeeder seeder = new DevSupportKbSeeder(knowledgeBase, groups, articles);
        int created = seeder.seed();

        assertThat(created).isEqualTo(4);
        verify(knowledgeBase, times(2)).createGroup(any());
        verify(knowledgeBase, times(4)).publish(any());

        ArgumentCaptor<ArticleDraft> drafts = ArgumentCaptor.forClass(ArticleDraft.class);
        verify(knowledgeBase, times(4)).createArticle(drafts.capture());
        assertThat(drafts.getAllValues()).extracting(ArticleDraft::featuredPosition).containsExactly(1, 2, 3, null);
        // Suggested questions in both English and Vietnamese must match seeded titles/bodies.
        String allNormalized = drafts.getAllValues().stream()
                .map(d -> SearchText.normalize(d.title() + " " + d.body()))
                .reduce("", (a, b) -> a + " " + b);
        assertThat(allNormalized).contains("not enough credit", "run your first workflow", "run failed");
        assertThat(allNormalized).contains("thieu credit", "chay workflow dau tien", "luot chay bi loi");
    }

    @Test
    void skipsExistingSlugsIdempotently() {
        KnowledgeBaseService knowledgeBase = mock(KnowledgeBaseService.class);
        TopicGroupRepository groups = mock(TopicGroupRepository.class);
        ArticleRepository articles = mock(ArticleRepository.class);

        when(groups.findAllByOrderByPositionAscNameAsc()).thenReturn(List.of());
        when(articles.findByFeaturedPositionNotNull()).thenReturn(List.of());
        when(articles.existsBySlug(any())).thenReturn(true);

        DevSupportKbSeeder seeder = new DevSupportKbSeeder(knowledgeBase, groups, articles);
        int created = seeder.seed();

        assertThat(created).isZero();
        verify(knowledgeBase, never()).createGroup(any());
        verify(knowledgeBase, never()).createArticle(any());
        verify(knowledgeBase, never()).publish(any());
    }
}
