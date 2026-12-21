package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.workflow.api.WorkflowView;
import com.flowcortex.workflow.application.WorkflowBookmarkService.BookmarkPage;
import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.infrastructure.BookmarkedWorkflowRow;
import com.flowcortex.workflow.infrastructure.WorkflowBookmarkRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class WorkflowBookmarkServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private WorkflowRepository workflows;
    private WorkflowBookmarkRepository bookmarks;
    private WorkflowServiceImpl views;
    private WorkflowBookmarkService service;

    private final UUID callerId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        workflows = mock(WorkflowRepository.class);
        bookmarks = mock(WorkflowBookmarkRepository.class);
        views = mock(WorkflowServiceImpl.class);
        service = new WorkflowBookmarkService(workflows, bookmarks, views, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void setAndGetRequireVisibilityAndUpdateBookmarks() {
        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.set(callerId, workflowId, true)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.get(callerId, workflowId)).isInstanceOf(NotFoundException.class);

        when(workflows.findVisibleTo(workflowId, callerId)).thenReturn(Optional.of(mock(Workflow.class)));
        assertThat(service.set(callerId, workflowId, true)).isTrue();
        verify(bookmarks).insertIfAbsent(callerId, workflowId, NOW);

        assertThat(service.set(callerId, workflowId, false)).isFalse();
        verify(bookmarks).deleteByUserIdAndWorkflowId(callerId, workflowId);

        when(bookmarks.existsByUserIdAndWorkflowId(callerId, workflowId)).thenReturn(true);
        assertThat(service.get(callerId, workflowId)).isTrue();
    }

    @Test
    void pageMapsVisibleBookmarksWithTimestamps() {
        Workflow wf = mock(Workflow.class);
        when(wf.getId()).thenReturn(workflowId);
        WorkflowView view = mock(WorkflowView.class);
        Instant savedAt = NOW.minusSeconds(30);

        when(bookmarks.pageVisible(callerId, PageRequest.of(0, 10)))
                .thenReturn(List.of(new BookmarkedWorkflowRow(wf, savedAt)));
        when(views.toViews(List.of(wf), callerId, Set.of(workflowId))).thenReturn(List.of(view));
        when(bookmarks.countVisible(callerId)).thenReturn(1L);

        BookmarkPage page = service.page(callerId, 0, 10);
        assertThat(page.total()).isEqualTo(1L);
        assertThat(page.data()).singleElement().satisfies(item -> {
            assertThat(item.workflow()).isSameAs(view);
            assertThat(item.bookmarkedAt()).isEqualTo(savedAt);
        });
    }
}
