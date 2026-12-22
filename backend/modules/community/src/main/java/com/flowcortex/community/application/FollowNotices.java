package com.flowcortex.community.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.notification.api.GroupedNotification;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.notification.api.NotificationTypes;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Tells a member who followed them: one notification per member and day that grows with each new follower, and at
 * most one mention of the same follower a day however often they follow and unfollow.
 */
@Component
class FollowNotices {

    private final RelationRepository relations;
    private final MemberRepository members;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    FollowNotices(RelationRepository relations, MemberRepository members, ApplicationEventPublisher events,
            Clock clock) {
        this.relations = relations;
        this.members = members;
        this.events = events;
        this.clock = clock;
    }

    /** Runs in the transaction that stored the follow. A follower whose page went off meanwhile is not named. */
    void announce(UUID memberId, String memberUsername, UUID followerId) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), MemberProfileService.ZONE);
        Optional<String> shown = members.displayName(followerId);
        relations.lockNotices(memberId);
        if (shown.isEmpty() || !relations.claimNotice(memberId, followerId, today)) {
            return;
        }
        String name = shown.get();
        int followers = relations.noticesOn(memberId, today);
        UUID id = UUID.nameUUIDFromBytes(("new-follower:" + memberId + ":" + today).getBytes(UTF_8));
        boolean single = followers == 1;
        events.publishEvent(new GroupedNotification(new NotificationRequested(id, memberId,
                NotificationTypes.NEW_FOLLOWER,
                single ? "notification.newFollower.one.title" : "notification.newFollower.many.title", null,
                single ? List.of(name) : List.of(name, followers - 1), "/u/" + memberUsername + "?list=followers"),
                followers));
    }
}
