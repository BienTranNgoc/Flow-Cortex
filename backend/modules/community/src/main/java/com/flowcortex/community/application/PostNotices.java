package com.flowcortex.community.application;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.notification.api.GroupedNotification;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.notification.api.NotificationTypes;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Tells an author about replies, one notification each, and likes, one per post and day that grows. Nothing is sent
 * for the author's own actions, nor when the author may not see who acted. It also tells an author that
 * staff hid their content, naming nobody. Each notice belongs to the transaction that stored what it is about.
 */
@Component
class PostNotices {

    private final MemberRepository members;
    private final PostRepository posts;
    private final RelationRepository relations;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    PostNotices(MemberRepository members, PostRepository posts, RelationRepository relations,
            ApplicationEventPublisher events, Clock clock) {
        this.members = members;
        this.posts = posts;
        this.relations = relations;
        this.events = events;
        this.clock = clock;
    }

    void replied(Post post, UUID replyId, UUID replier) {
        if (post.authorId().equals(replier)) {
            return;
        }
        members.nameShownTo(post.authorId(), replier).ifPresent(name -> events.publishEvent(
                new NotificationRequested(replyId, post.authorId(), NotificationTypes.POST_REPLY,
                        "notification.postReply.title", null, List.of(name), link(post.id()))));
    }

    void liked(Post post, UUID liker) {
        if (!post.authorId().equals(liker)) {
            members.nameShownTo(post.authorId(), liker).ifPresent(name -> announceLike(post, liker, name));
        }
    }

    /** Has no choice of its own on purpose: only switching off every in-app notification silences it. */
    void hidden(UUID authorId, Kind kind, UUID postId) {
        boolean post = kind == Kind.POST;
        events.publishEvent(new NotificationRequested(UUID.randomUUID(), authorId, "community_hidden",
                post ? "notification.communityHidden.post.title" : "notification.communityHidden.reply.title",
                "notification.communityHidden.body", List.of(), post ? null : link(postId)));
    }

    private void announceLike(Post post, UUID liker, String name) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), MemberProfileService.ZONE);
        relations.lockNotices(post.authorId());
        if (!posts.claimLikeNotice(post.id(), liker, today)) {
            return;
        }
        int likers = posts.likeNoticesOn(post.id(), today);
        UUID id = UUID.nameUUIDFromBytes(("post-like:" + post.id() + ":" + today).getBytes(UTF_8));
        boolean single = likers == 1;
        events.publishEvent(new GroupedNotification(new NotificationRequested(id, post.authorId(),
                NotificationTypes.POST_LIKE,
                single ? "notification.postLike.one.title" : "notification.postLike.many.title", null,
                single ? List.of(name) : List.of(name, likers - 1), link(post.id())), likers));
    }

    private static String link(UUID postId) {
        return "/community/posts/" + postId;
    }
}
