package com.flowcortex.community.application;

import com.flowcortex.community.application.PostService.Author;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.ReplyRepository;
import com.flowcortex.community.infrastructure.ReplyRepository.Reply;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Replies under a post, for whoever may see the post. */
@Service
public class ReplyService {

    public record ReplyView(UUID id, Author author, boolean own, String body, Instant createdAt) {
    }

    private final ReplyRepository replies;
    private final PostAccess access;
    private final PostNotices notices;
    private final ProfileAvatars avatars;
    private final RateLimiter replyLimit;
    private final Clock clock;

    ReplyService(ReplyRepository replies, PostAccess access, PostNotices notices, ProfileAvatars avatars,
            RateLimiters rateLimiters, Clock clock) {
        this.replies = replies;
        this.access = access;
        this.notices = notices;
        this.avatars = avatars;
        this.replyLimit = rateLimiters.named(CommunityConfig.REPLY);
        this.clock = clock;
    }

    /** Oldest first. */
    @Transactional(readOnly = true)
    public CursorPage<ReplyView> list(UUID postId, UUID viewer, PageCursor cursor, int size) {
        access.require(postId, viewer);
        CursorPage<Reply> page = CursorPage.of(replies.list(postId, viewer, MemberProfileService.at(cursor),
                MemberProfileService.id(cursor), size + 1), size, row -> new PageCursor(row.createdAt(), row.id()));
        Set<UUID> withAvatar = avatars.present(page.items().stream().map(Reply::authorId)
                .collect(Collectors.toSet()));
        return page.map(row -> new ReplyView(row.id(),
                new Author(row.username(), row.name(), withAvatar.contains(row.authorId())),
                row.authorId().equals(viewer), row.body(), row.createdAt()));
    }

    /**
     * @return the id of the new reply
     * @throws com.flowcortex.shared.web.UnprocessableEntityException {@code COMMUNITY_PROFILE_REQUIRED}
     * @throws CommunityRateLimitedException past the hourly limit
     */
    public UUID add(UUID caller, UUID postId, String body) {
        Post post = access.require(postId, caller);
        access.requirePage(caller);
        PostAccess.spend(replyLimit, caller, new LocalizedMessage("community.reply.rateLimited"));
        UUID id = UUID.randomUUID();
        access.withAuthor(post, caller, () -> {
            if (!replies.insert(id, postId, caller, PlainText.of(body), clock.instant())) {
                throw PostAccess.notFound();
            }
            notices.replied(post, id, caller);
        });
        return id;
    }

    /** Works on a post the caller can no longer see, so nobody is locked out of removing their own words. */
    public void delete(UUID caller, UUID postId, UUID replyId) {
        if (!replies.delete(replyId, postId, caller)) {
            throw new NotFoundException(new LocalizedMessage("community.reply.notFound"));
        }
    }
}
