package com.flowcortex.support.kb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.support.kb.KnowledgeBaseService.FeaturedArticle;
import com.flowcortex.support.kb.KnowledgeBaseService.PublishedArticle;
import com.flowcortex.support.kb.KnowledgeBaseService.PublishedGroup;
import com.flowcortex.support.kb.KnowledgeBaseService.SearchHit;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KbControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-20T12:00:00Z");

    @Test
    void publicEndpointsDelegateToKnowledgeBaseService() {
        KnowledgeBaseService kb = mock(KnowledgeBaseService.class);
        KbController controller = new KbController(kb);

        List<PublishedGroup> groups = List.of(new PublishedGroup(UUID.randomUUID(), "Account", 1, List.of()));
        List<FeaturedArticle> featured = List.of(new FeaturedArticle("start", "Start", 1));
        PublishedArticle article = new PublishedArticle("start", "Start", "Body", UUID.randomUUID(), "Account", NOW,
                NOW);
        List<SearchHit> hits = List.of(new SearchHit("start", "Start", "Account"));

        when(kb.publishedGroups()).thenReturn(groups);
        when(kb.featured()).thenReturn(featured);
        when(kb.publishedArticle("start")).thenReturn(article);
        when(kb.searchHits("start", 10)).thenReturn(hits);

        assertThat(controller.groups()).isSameAs(groups);
        assertThat(controller.featured()).isSameAs(featured);
        assertThat(controller.article("start")).isSameAs(article);
        assertThat(controller.search("start")).isSameAs(hits);
    }
}
