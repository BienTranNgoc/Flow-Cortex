package com.flowcortex.support.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.flowcortex.support.kb.KnowledgeBaseService;
import com.flowcortex.support.kb.KnowledgeBaseService.ScoredArticle;
import java.util.List;
import org.junit.jupiter.api.Test;

class RetrieverTest {

    @Test
    void retrieveDelegatesToKnowledgeBaseWithPromptMaxArticles() {
        KnowledgeBaseService kb = mock(KnowledgeBaseService.class);
        Retriever retriever = new Retriever(kb);
        List<ScoredArticle> expected = List.of(new ScoredArticle("slug", "Title", "Body", "Group", 2));
        when(kb.search("question", PromptBuilder.MAX_ARTICLES)).thenReturn(expected);

        assertThat(retriever.retrieve("question")).isSameAs(expected);
    }
}
