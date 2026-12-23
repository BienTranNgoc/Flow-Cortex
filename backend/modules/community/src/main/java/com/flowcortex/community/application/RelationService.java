package com.flowcortex.community.application;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.MemberRepository.Member;
import com.flowcortex.community.infrastructure.MemberRepository.Target;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Follow, unfollow, block and unblock. A member the caller cannot see is the same 404 as one that does not exist, and
 * nothing here tells the other side about a block.
 */
@Service
public class RelationService {

    private final MemberRepository members;
    private final RelationRepository relations;
    private final FollowNotices notices;
    private final RateLimiter followLimit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    RelationService(MemberRepository members, RelationRepository relations, FollowNotices notices,
            RateLimiters rateLimiters, PlatformTransactionManager transactionManager, Clock clock) {
        this.members = members;
        this.relations = relations;
        this.notices = notices;
        this.followLimit = rateLimiters.named(CommunityConfig.FOLLOW);
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Following again changes nothing and spends nothing of the hourly budget.
     * @throws UnprocessableEntityException {@code COMMUNITY_SELF} on the caller's own name,
     *         {@code COMMUNITY_PROFILE_REQUIRED} when the caller has no page others could see them on
     * @throws CommunityRateLimitedException past the hourly limit
     */
    public void follow(UUID caller, String username) {
        Member member = members.findVisible(username, caller).orElseThrow(MemberProfileService::notFound);
        requireOther(caller, member.userId());
        if (member.following()) {
            return;
        }
        if (!members.isListed(caller)) {
            throw new UnprocessableEntityException(new LocalizedMessage("community.follow.profileRequired"),
                    "COMMUNITY_PROFILE_REQUIRED");
        }
        Optional<Duration> wait = followLimit.tryAcquire(caller.toString());
        if (wait.isPresent()) {
            throw new CommunityRateLimitedException(new LocalizedMessage("community.follow.rateLimited"), wait.get());
        }
        transaction.executeWithoutResult(status -> {
            relations.lockPair(caller, member.userId());
            // A block committed since the read above; without the lock the follow could outlive it.
            if (relations.blockedEitherWay(caller, member.userId())) {
                throw MemberProfileService.notFound();
            }
            if (relations.insertFollow(caller, member.userId(), clock.instant())) {
                notices.announce(member.userId(), member.username(), caller);
            }
        });
    }

    /** Succeeds whatever the name is, so it cannot be used to ask whether a member exists. */
    public void unfollow(UUID caller, String username) {
        relations.deleteFollow(caller, username);
    }

    /** Removes the follows in both directions with it. */
    public Block block(UUID caller, String username) {
        Target target = members.findBlockable(username, caller).orElseThrow(MemberProfileService::notFound);
        requireOther(caller, target.userId());
        return transaction.execute(status -> {
            relations.lockPair(caller, target.userId());
            relations.deleteFollowsBetween(caller, target.userId());
            return relations.block(caller, target.userId(), target.username(), target.name(), clock.instant());
        });
    }

    public void unblock(UUID caller, UUID blockId) {
        if (!relations.deleteBlock(caller, blockId)) {
            throw new NotFoundException(new LocalizedMessage("community.block.notFound"));
        }
    }

    public CursorPage<Block> blocks(UUID caller, PageCursor cursor, int size) {
        return CursorPage.of(relations.blocks(caller, MemberProfileService.at(cursor), MemberProfileService.id(cursor),
                size + 1), size, block -> new PageCursor(block.createdAt(), block.id()));
    }

    private static void requireOther(UUID caller, UUID target) {
        if (caller.equals(target)) {
            throw new UnprocessableEntityException(new LocalizedMessage("community.self"), "COMMUNITY_SELF");
        }
    }
}
