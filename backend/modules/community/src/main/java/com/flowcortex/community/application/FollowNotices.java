package com.flowcortex.community.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.notification.api.GroupedNotification;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.notification.api.NotificationTypes;
import com.flowcortex.user.api.UserDirectory;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
    private final UserDirectory users;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    FollowNotices(RelationRepository relations, UserDirectory users, ApplicationEventPublisher events, Clock clock) {
        this.relations = relations;
        this.users = users;
        this.events = events;
        this.clock = clock;
    }

    /** Runs in the transaction that stored the follow. */
    void announce(UUID memberId, String memberUsername, UUID followerId) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), MemberProfileService.ZONE);
        relations.lockNotices(memberId);
        if (!relations.claimNotice(memberId, followerId, today)) {
            return;
        }
        int followers = relations.noticesOn(memberId, today);
        String name = users.findNamesByIds(Set.of(followerId)).get(followerId);
        UUID id = UUID.nameUUIDFromBytes(("new-follower:" + memberId + ":" + today).getBytes(UTF_8));
        boolean single = followers == 1;
        events.publishEvent(new GroupedNotification(new NotificationRequested(id, memberId,
                NotificationTypes.NEW_FOLLOWER,
                single ? "notification.newFollower.one.title" : "notification.newFollower.many.title", null,
                single ? List.of(name) : List.of(name, followers - 1), "/u/" + memberUsername + "?list=followers"),
                followers));
    }
}
