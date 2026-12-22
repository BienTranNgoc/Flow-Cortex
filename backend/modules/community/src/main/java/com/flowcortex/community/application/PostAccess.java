package com.flowcortex.community.application;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The checks every write in the feed starts with. A post the caller may not see is the same 404 as an unknown one. */
@Component
class PostAccess {

    private final PostRepository posts;
    private final MemberRepository members;
    private final RelationRepository relations;
    private final TransactionTemplate transaction;

    PostAccess(PostRepository posts, MemberRepository members, RelationRepository relations,
            PlatformTransactionManager transactionManager) {
        this.posts = posts;
        this.members = members;
        this.relations = relations;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    static NotFoundException notFound() {
        return new NotFoundException(new LocalizedMessage("community.post.notFound"));
    }

    Post require(UUID postId, UUID viewer) {
        return posts.find(postId, viewer).orElseThrow(PostAccess::notFound);
    }

    /** @throws UnprocessableEntityException {@code COMMUNITY_PROFILE_REQUIRED} when nobody could see who the caller is */
    void requirePage(UUID caller) {
        if (!members.isListed(caller)) {
            throw new UnprocessableEntityException(new LocalizedMessage("community.post.profileRequired"),
                    "COMMUNITY_PROFILE_REQUIRED");
        }
    }

    static void spend(RateLimiter limit, UUID caller, LocalizedMessage refusal) {
        Optional<Duration> wait = limit.tryAcquire(caller.toString());
        if (wait.isPresent()) {
            throw new CommunityRateLimitedException(refusal, wait.get());
        }
    }

    /** Runs {@code write} in a transaction that no block between the caller and the author can slip past. */
    void withAuthor(Post post, UUID caller, Runnable write) {
        transaction.executeWithoutResult(status -> {
            if (!post.authorId().equals(caller)) {
                relations.lockPair(caller, post.authorId());
                if (relations.blockedEitherWay(caller, post.authorId())) {
                    throw notFound();
                }
            }
            write.run();
        });
    }
}
