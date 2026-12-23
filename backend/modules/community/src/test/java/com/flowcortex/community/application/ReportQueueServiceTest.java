package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.community.application.ReportQueueService.ReasonCount;
import com.flowcortex.community.application.ReportQueueService.ReportedView;
import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.ReportRepository;
import com.flowcortex.community.infrastructure.ReportRepository.Changed;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.community.infrastructure.ReportRepository.ReportLine;
import com.flowcortex.community.infrastructure.ReportRepository.ReportedContent;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class ReportQueueServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");

    private final ReportRepository reports = mock(ReportRepository.class);
    private final PostRepository posts = mock(PostRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ReportQueueService service = new ReportQueueService(reports, posts,
            new PostImages(mock(MediaJobs.class), "media"), new PostNotices(mock(MemberRepository.class), posts,
                    mock(RelationRepository.class), events, clock), clock);

    private final UUID staff = UUID.randomUUID();
    private final UUID author = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();
    private final UUID replyId = UUID.randomUUID();

    @BeforeEach
    void reportedContent() {
        when(reports.isReported(any(), any())).thenReturn(true);
    }

    @Test
    void aRowCountsReasonsMostGivenFirstAndKeepsOnlyWrittenNotes() {
        when(reports.page(true, 20, 40)).thenReturn(List.of(
                new ReportedContent(Kind.POST, postId, "ann", "Ann", "Hello", false, 3, NOW)));
        when(reports.count(true)).thenReturn(41L);
        when(reports.lines(List.of(postId), true)).thenReturn(List.of(new ReportLine(postId, "other", "rude"),
                new ReportLine(postId, "spam", null), new ReportLine(postId, "spam", "ads")));

        PageView<ReportedView> page = service.list(true, 2, 20);

        assertThat(page.total()).isEqualTo(41);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().reasons())
                .containsExactly(new ReasonCount("spam", 2), new ReasonCount("other", 1));
        assertThat(page.items().getFirst().notes()).containsExactly("rude", "ads");
    }

    @Test
    void hidingTellsTheAuthorOnceAndNamesNobody() {
        when(reports.setHidden(Kind.POST, postId, true)).thenReturn(Optional.of(new Changed(author, postId)),
                Optional.empty());
        when(reports.setHidden(Kind.REPLY, replyId, true)).thenReturn(Optional.of(new Changed(author, postId)));

        service.hide(staff, Kind.POST, postId);
        service.hide(staff, Kind.POST, postId);
        service.hide(staff, Kind.REPLY, replyId);

        ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
        verify(events, times(2)).publishEvent(sent.capture());
        assertThat(sent.getAllValues()).allSatisfy(event ->
                assertThat(event).isInstanceOfSatisfying(NotificationRequested.class, notice -> {
                    assertThat(notice.memberId()).isEqualTo(author);
                    assertThat(notice.args()).isEmpty();
                }));
        assertThat(sent.getAllValues()).extracting(event -> ((NotificationRequested) event).titleCode())
                .containsExactly("notification.communityHidden.post.title", "notification.communityHidden.reply.title");
        assertThat(sent.getAllValues()).extracting(event -> ((NotificationRequested) event).link())
                .containsExactly(null, "/community/posts/" + postId);
        verify(reports, times(2)).close(Kind.POST, postId, "hidden", staff, NOW);
    }

    @Test
    void dismissingLeavesTheContentAndRestoringTellsNobody() {
        service.dismiss(staff, Kind.REPLY, replyId);
        verify(reports).close(Kind.REPLY, replyId, "dismissed", staff, NOW);
        verify(reports, never()).setHidden(any(), any(), anyBoolean());

        service.restore(Kind.POST, postId);
        verify(reports).setHidden(Kind.POST, postId, false);
        verifyNoInteractions(events);
    }

    @Test
    void contentWithoutAReportCannotBeActedOn() {
        when(reports.isReported(any(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.hide(staff, Kind.POST, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.restore(Kind.POST, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.dismiss(staff, Kind.POST, postId)).isInstanceOf(NotFoundException.class);
        verify(reports, never()).setHidden(any(), any(), anyBoolean());
    }
}
