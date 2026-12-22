package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.DiscoveryExclusions;
import com.flowcortex.workflow.api.MarketplaceItemView;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.application.MarketplaceQuery.Browse;
import com.flowcortex.workflow.application.MarketplaceService.CatalogueStats;
import com.flowcortex.workflow.application.MarketplaceService.MarketplacePage;
import com.flowcortex.workflow.application.MarketplaceService.StepTypeFacet;
import com.flowcortex.workflow.application.MarketplaceService.WorkflowCounts;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries.CataloguePage;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries.CatalogueRow;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries.Facet;
import com.flowcortex.workflow.infrastructure.MarketplaceQueries.Stats;
import com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class MarketplaceServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowRepository workflows;
    private MarketplaceQueries queries;
    private WorkflowServiceImpl views;
    private WorkflowBookmarkRepository bookmarks;
    private UserDirectory users;
    private ObjectProvider<DiscoveryExclusions> exclusions;
    private MarketplaceService service;

    private final UUID callerId = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        workflows = mock(WorkflowRepository.class);
        queries = mock(MarketplaceQueries.class);
        views = mock(WorkflowServiceImpl.class);
        bookmarks = mock(WorkflowBookmarkRepository.class);
        users = mock(UserDirectory.class);
        exclusions = mock(ObjectProvider.class);
        service = new MarketplaceService(workflows, queries, views, bookmarks, users, exclusions,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void browseMapsRowsDropsMissingHandlesSystemOwnerAndRatings() {
        Browse browse = mock(Browse.class);
        when(queries.page(browse)).thenReturn(new CataloguePage(List.of(), 0L));
        MarketplacePage empty = service.browse(callerId, browse);
        assertThat(empty.data()).isEmpty();
        assertThat(empty.total()).isZero();

        UUID wf1Id = UUID.randomUUID();
        UUID wf2Id = UUID.randomUUID();
        UUID vanishedId = UUID.randomUUID();
        UUID authorId = UUID.randomUUID();

        CatalogueRow r1 = new CatalogueRow(wf1Id, 12, 3, 10);
        CatalogueRow r2 = new CatalogueRow(wf2Id, 5, 0, 0);
        CatalogueRow r3 = new CatalogueRow(vanishedId, 1, 1, 5);

        Workflow wf1 = mock(Workflow.class);
        when(wf1.getId()).thenReturn(wf1Id);
        Workflow wf2 = mock(Workflow.class);
        when(wf2.getId()).thenReturn(wf2Id);

        WorkflowView v1 = mock(WorkflowView.class);
        when(v1.ownerId()).thenReturn(authorId);
        WorkflowView v2 = mock(WorkflowView.class);
        when(v2.ownerId()).thenReturn(Workflow.SYSTEM_OWNER_ID);

        when(queries.page(browse)).thenReturn(new CataloguePage(List.of(r1, r2, r3), 3L));
        when(workflows.findAllById(List.of(wf1Id, wf2Id, vanishedId))).thenReturn(List.of(wf1, wf2));
        when(views.toViews(List.of(wf1, wf2), callerId)).thenReturn(List.of(v1, v2));
        when(users.findNamesByIds(Set.of(authorId))).thenReturn(Map.of(authorId, "Alice"));
        when(queries.bookmarkedAmong(callerId, List.of(wf1Id, wf2Id, vanishedId))).thenReturn(Set.of(wf1Id));

        MarketplacePage page = service.browse(callerId, browse);
        assertThat(page.total()).isEqualTo(3L);
        assertThat(page.data()).hasSize(2);

        MarketplaceItemView item1 = page.data().get(0);
        assertThat(item1.authorName()).isEqualTo("Alice");
        assertThat(item1.ratingAverage()).isEqualByComparingTo(new BigDecimal("3.33"));
        assertThat(item1.bookmarked()).isTrue();

        MarketplaceItemView item2 = page.data().get(1);
        assertThat(item2.authorName()).isNull();
        assertThat(item2.ratingAverage()).isNull();
        assertThat(item2.bookmarked()).isFalse();
    }

    @Test
    void recommendedAndSimilarHonorVisibilityAndExclusions() {
        UUID excludedId = UUID.randomUUID();
        UUID wfId = UUID.randomUUID();
        DiscoveryExclusions excl = () -> Set.of(excludedId);

        when(exclusions.orderedStream()).thenAnswer(inv -> Stream.of(excl));
        when(queries.recommended(callerId, 5, NOW, Set.of(excludedId))).thenReturn(List.of());
        assertThat(service.recommended(callerId, 5)).isEmpty();
        verify(queries).recommended(callerId, 5, NOW, Set.of(excludedId));

        when(workflows.findVisibleTo(wfId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.similar(callerId, wfId, 4)).isInstanceOf(NotFoundException.class);

        when(workflows.findVisibleTo(excludedId, callerId)).thenReturn(Optional.of(mock(Workflow.class)));
        assertThat(service.similar(callerId, excludedId, 4)).isEmpty();

        when(workflows.findVisibleTo(wfId, callerId)).thenReturn(Optional.of(mock(Workflow.class)));
        when(queries.similar(callerId, wfId, 4, NOW, Set.of(excludedId))).thenReturn(List.of());
        assertThat(service.similar(callerId, wfId, 4)).isEmpty();
        verify(queries).similar(callerId, wfId, 4, NOW, Set.of(excludedId));
    }

    @Test
    void facetsStatsAndCountsDelegateToQueriesAndBookmarks() {
        when(queries.facets()).thenReturn(List.of(new Facet("llm_text", 4L)));
        assertThat(service.facets()).containsExactly(new StepTypeFacet("llm_text", 4L));

        when(queries.stats()).thenReturn(new Stats(12L, 3L));
        assertThat(service.stats()).isEqualTo(new CatalogueStats(12L, 3L));

        when(queries.countMine(callerId)).thenReturn(7L);
        when(bookmarks.countVisible(callerId)).thenReturn(2L);
        assertThat(service.counts(callerId)).isEqualTo(new WorkflowCounts(7L, 2L));
    }
}
