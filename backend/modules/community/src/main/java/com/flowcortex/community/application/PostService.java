package com.flowcortex.community.application;

import static com.flowcortex.community.application.MemberProfileService.at;
import static com.flowcortex.community.application.MemberProfileService.id;

import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.PopularPosition;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.PostRepository.PostImage;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.shared.ratelimit.RateLimiter;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.PublishedWorkflows;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The feed and what a member does with a post. A post follows its author's profile choices: whoever may see the
 * profile may see the post, and everyone else gets the 404 of an unknown one.
 */
@Service
public class PostService {

    private static final Duration POPULAR_WINDOW = Duration.ofDays(30);

    public record Author(String username, String name, boolean hasAvatar) {
    }

    public record Image(UUID id, String url, int width, int height) {
    }

    /** The attached workflow; both parts are null once it is not published to everyone any more. */
    public record AttachedWorkflow(UUID id, String name) {
    }

    /** @param workflow null when none was attached */
    public record PostView(UUID id, Author author, boolean own, String body, Instant createdAt, Instant editedAt,
            List<Image> images, AttachedWorkflow workflow, long likes, long replies, boolean liked, boolean saved) {
    }

    private final PostRepository posts;
    private final PostAccess access;
    private final PostImages images;
    private final PostNotices notices;
    private final ProfileAvatars avatars;
    private final PublishedWorkflows workflows;
    private final RateLimiter postLimit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    PostService(PostRepository posts, PostAccess access, PostImages images, PostNotices notices,
            ProfileAvatars avatars, PublishedWorkflows workflows, RateLimiters rateLimiters,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.posts = posts;
        this.access = access;
        this.images = images;
        this.notices = notices;
        this.avatars = avatars;
        this.workflows = workflows;
        this.postLimit = rateLimiters.named(CommunityConfig.POST);
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** @param cursor as an earlier page of the same sort returned it; null reads the first page */
    @Transactional(readOnly = true)
    public CursorPage<PostView> feed(UUID viewer, FeedSort sort, String cursor, int size) {
        CursorPage<Post> page = switch (sort) {
            case NEWEST, FOLLOWING -> {
                PageCursor after = PageCursor.decode(cursor);
                yield CursorPage.of(posts.newest(viewer, sort == FeedSort.FOLLOWING, at(after), id(after), size + 1),
                        size, PostService::position);
            }
            case SAVED -> {
                PageCursor after = PageCursor.decode(cursor);
                yield CursorPage.of(posts.saved(viewer, at(after), id(after), size + 1), size, PostService::position);
            }
            case POPULAR -> popular(viewer, PopularCursor.decode(cursor), size);
        };
        return new CursorPage<>(views(page.items(), viewer), page.nextCursor());
    }

    private CursorPage<Post> popular(UUID viewer, PopularCursor after, int size) {
        Instant asOf = after == null ? clock.instant().truncatedTo(ChronoUnit.MICROS) : after.asOf();
        List<Post> rows = posts.popular(viewer, asOf.minus(POPULAR_WINDOW), asOf,
                after == null ? null : new PopularPosition(after.likes(), after.at(), after.id()), size + 1);
        return CursorPage.of(rows, size, post -> new PopularCursor(asOf, post.rank(), post.position(), post.id()));
    }

    @Transactional(readOnly = true)
    public PostView get(UUID postId, UUID viewer) {
        return view(access.require(postId, viewer), viewer);
    }

    /**
     * Publishes a post. Not transactional as a whole: the images are copied before the write.
     * @param workflowId a workflow published to everyone, or null
     * @throws UnprocessableEntityException {@code COMMUNITY_PROFILE_REQUIRED}, {@code COMMUNITY_WORKFLOW_UNAVAILABLE}
     *         or {@code COMMUNITY_IMAGE_REFUSED}
     * @throws CommunityRateLimitedException past the hourly limit
     */
    public PostView create(UUID caller, String body, List<UUID> imageUploadIds, UUID workflowId) {
        access.requirePage(caller);
        if (workflowId != null && !workflows.names(Set.of(workflowId)).containsKey(workflowId)) {
            throw new UnprocessableEntityException(new LocalizedMessage("community.post.workflowUnavailable"),
                    "COMMUNITY_WORKFLOW_UNAVAILABLE");
        }
        PostAccess.spend(postLimit, caller, new LocalizedMessage("community.post.rateLimited"));
        UUID id = UUID.randomUUID();
        List<PostImage> kept = images.keep(caller, id, imageUploadIds);
        try {
            images.confirm(kept);
            transaction.executeWithoutResult(status -> {
                posts.insert(id, caller, PlainText.of(body), workflowId, clock.instant());
                posts.insertImages(kept);
            });
        } catch (RuntimeException e) {
            releaseUnlessSaved(id, kept, e);
            throw e;
        }
        return get(id, caller);
    }

    /** A commit whose answer was lost may have gone through, and that post needs its images. */
    private void releaseUnlessSaved(UUID postId, List<PostImage> kept, RuntimeException failure) {
        try {
            if (posts.images(Set.of(postId)).isEmpty()) {
                images.release(kept);
            }
        } catch (RuntimeException e) {
            failure.addSuppressed(e);
        }
    }

    /** Changes the text only; images and the attached workflow stay. */
    @Transactional
    public PostView edit(UUID caller, UUID postId, String body) {
        if (!posts.updateBody(postId, caller, PlainText.of(body), clock.instant())) {
            throw PostAccess.notFound();
        }
        return get(postId, caller);
    }

    /** Removes the post with its replies, likes, saves and images for good. */
    public void delete(UUID caller, UUID postId) {
        List<PostImage> stored = posts.images(Set.of(postId)).getOrDefault(postId, List.of());
        if (!posts.delete(postId, caller)) {
            throw PostAccess.notFound();
        }
        images.release(stored);
    }

    /** Liking again changes nothing. */
    public void like(UUID caller, UUID postId) {
        Post post = access.require(postId, caller);
        if (post.liked()) {
            return;
        }
        access.requirePage(caller);
        access.withAuthor(post, caller, () -> {
            if (posts.like(postId, caller, clock.instant())) {
                notices.liked(post, caller);
            }
        });
    }

    /** Succeeds whatever the id is, so a like can be taken back from a post that is no longer shown. */
    public void unlike(UUID caller, UUID postId) {
        posts.unlike(postId, caller);
    }

    /** Only the caller ever sees what they saved, so it needs no page of their own. */
    public void save(UUID caller, UUID postId) {
        access.require(postId, caller);
        posts.save(postId, caller, clock.instant());
    }

    public void unsave(UUID caller, UUID postId) {
        posts.unsave(postId, caller);
    }

    private PostView view(Post post, UUID viewer) {
        return views(List.of(post), viewer).getFirst();
    }

    private List<PostView> views(List<Post> rows, UUID viewer) {
        Set<UUID> withAvatar = avatars.present(rows.stream().map(Post::authorId).collect(Collectors.toSet()));
        Map<UUID, String> names = workflows.names(rows.stream().map(Post::workflowId).filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        Map<UUID, List<PostImage>> stored = posts.images(rows.stream().map(Post::id).toList());
        return rows.stream().map(post -> new PostView(post.id(),
                new Author(post.username(), post.name(), withAvatar.contains(post.authorId())),
                post.authorId().equals(viewer), post.body(), post.createdAt(), post.editedAt(),
                stored.getOrDefault(post.id(), List.of()).stream()
                        .map(image -> new Image(image.id(), images.url(image), image.width(), image.height())).toList(),
                attached(post.workflowId(), names), post.likes(), post.replies(), post.liked(), post.saved()))
                .toList();
    }

    private static AttachedWorkflow attached(UUID workflowId, Map<UUID, String> names) {
        if (workflowId == null) {
            return null;
        }
        String name = names.get(workflowId);
        return new AttachedWorkflow(name == null ? null : workflowId, name);
    }

    private static PageCursor position(Post post) {
        return new PageCursor(post.position(), post.id());
    }
}
