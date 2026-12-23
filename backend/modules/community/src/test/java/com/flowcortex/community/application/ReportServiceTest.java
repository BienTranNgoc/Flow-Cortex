package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.ReplyRepository;
import com.flowcortex.community.infrastructure.ReplyRepository.Reply;
import com.flowcortex.community.infrastructure.ReportRepository;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class ReportServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-23T08:00:00Z");

    private final PostRepository posts = mock(PostRepository.class);
    private final ReplyRepository replies = mock(ReplyRepository.class);
    private final ReportRepository reports = mock(ReportRepository.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final RateLimiters limiters = new RateLimiters(List.of(new CommunityConfig().communityReportLimit()),
            new InMemoryRateLimitStore(clock), mock(RateLimitTelemetry.class));
    private final ReportService service = new ReportService(new PostAccess(posts, mock(MemberRepository.class),
            mock(RelationRepository.class), mock(PlatformTransactionManager.class)), replies, reports, limiters, clock);

    private final UUID caller = UUID.randomUUID();
    private final UUID author = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();
    private final UUID replyId = UUID.randomUUID();

    @BeforeEach
    void anotherMembersContent() {
        when(posts.find(postId, caller)).thenReturn(Optional.of(post(author)));
        when(replies.find(replyId, postId, caller)).thenReturn(Optional.of(reply(author)));
    }

    private Post post(UUID writer) {
        return new Post(postId, writer, "ann", "Ann", "Hello", null, NOW, null, 0, 0, false, false, NOW, 0);
    }

    private Reply reply(UUID writer) {
        return new Reply(replyId, writer, "ann", "Ann", "Nice", NOW);
    }

    @Test
    void aReportKeepsItsReasonAndACleanNote() {
        service.reportPost(caller, postId, "scam", " asks for\u0000 money ");
        service.reportReply(caller, postId, replyId, "spam", " ");

        verify(reports).insert(any(), eq(Kind.POST), eq(postId), eq(caller), eq("scam"), eq("asks for money"),
                eq(NOW));
        verify(reports).insert(any(), eq(Kind.REPLY), eq(replyId), eq(caller), eq("spam"), eq(null), eq(NOW));
    }

    @Test
    void ownContentIsRefused() {
        when(posts.find(postId, caller)).thenReturn(Optional.of(post(caller)));
        when(replies.find(replyId, postId, caller)).thenReturn(Optional.of(reply(caller)));

        assertThatThrownBy(() -> service.reportPost(caller, postId, "spam", null))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(() -> service.reportReply(caller, postId, replyId, "spam", null))
                .isInstanceOfSatisfying(LocalizedStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
        verify(reports, never()).insert(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void contentTheCallerCannotSeeIsNotFound() {
        when(replies.find(replyId, postId, caller)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.reportReply(caller, postId, replyId, "spam", null))
                .isInstanceOf(NotFoundException.class);

        when(posts.find(postId, caller)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.reportPost(caller, postId, "spam", null))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.reportReply(caller, postId, replyId, "spam", null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void theEleventhReportOfAnHourIsRefusedAndARepeatedOneCostsNothing() {
        when(reports.exists(Kind.REPLY, replyId, caller)).thenReturn(true);
        service.reportReply(caller, postId, replyId, "spam", null);
        for (int i = 0; i < 10; i++) {
            service.reportPost(caller, postId, "spam", null);
        }

        assertThatThrownBy(() -> service.reportPost(caller, postId, "spam", null))
                .isInstanceOf(CommunityRateLimitedException.class);
        service.reportReply(caller, postId, replyId, "spam", null);

        verify(reports, times(10)).insert(any(), any(), any(), any(), any(), any(), any());
        verify(reports, never()).insert(any(), eq(Kind.REPLY), any(), any(), any(), any(), any());
    }
}
