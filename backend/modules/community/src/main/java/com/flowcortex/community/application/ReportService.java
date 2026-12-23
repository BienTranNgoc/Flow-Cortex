package com.flowcortex.community.application;

import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.ReplyRepository;
import com.flowcortex.community.infrastructure.ReplyRepository.Reply;
import com.flowcortex.community.infrastructure.ReportRepository;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * A member reports a post or reply they can see. Refusals, first to answer: the 404 of content they cannot see, 403 for
 * their own, 429 past the hourly limit. Reporting the same content again stores nothing, costs nothing and answers the
 * same.
 */
@Service
public class ReportService {

    private final PostAccess access;
    private final ReplyRepository replies;
    private final ReportRepository reports;
    private final RateLimiter limit;
    private final Clock clock;

    ReportService(PostAccess access, ReplyRepository replies, ReportRepository reports, RateLimiters rateLimiters,
            Clock clock) {
        this.access = access;
        this.replies = replies;
        this.reports = reports;
        this.limit = rateLimiters.named(CommunityConfig.REPORT);
        this.clock = clock;
    }

    /** @param details a note for staff, or null */
    public void reportPost(UUID caller, UUID postId, String reason, String details) {
        Post post = access.require(postId, caller);
        report(caller, Kind.POST, postId, post.authorId(), reason, details);
    }

    public void reportReply(UUID caller, UUID postId, UUID replyId, String reason, String details) {
        access.require(postId, caller);
        Reply reply = replies.find(replyId, postId, caller)
                .orElseThrow(() -> new NotFoundException(new LocalizedMessage("community.report.replyNotFound")));
        report(caller, Kind.REPLY, replyId, reply.authorId(), reason, details);
    }

    private void report(UUID caller, Kind kind, UUID contentId, UUID authorId, String reason, String details) {
        if (authorId.equals(caller)) {
            throw new LocalizedStatusException(HttpStatus.FORBIDDEN, new LocalizedMessage("community.report.own"));
        }
        if (reports.exists(kind, contentId, caller)) {
            return;
        }
        PostAccess.spend(limit, caller, new LocalizedMessage("community.report.rateLimited"));
        String note = details == null ? "" : PlainText.of(details);
        reports.insert(UUID.randomUUID(), kind, contentId, caller, reason, note.isEmpty() ? null : note,
                clock.instant());
    }
}
