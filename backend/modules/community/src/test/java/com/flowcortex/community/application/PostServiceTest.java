package com.flowcortex.community.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.flowcortex.community.infrastructure.MemberRepository;
import com.flowcortex.community.infrastructure.PostRepository;
import com.flowcortex.community.infrastructure.PostRepository.PopularPosition;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.PostRepository.PostImage;
import com.flowcortex.community.infrastructure.RelationRepository;
import com.flowcortex.community.infrastructure.ReplyRepository;
import com.flowcortex.media.api.KeptImage;
import com.flowcortex.media.api.MediaDownload;
import com.flowcortex.media.api.MediaJobs;
import com.flowcortex.media.api.UploadRejectedException;
import com.flowcortex.notification.api.GroupedNotification;
import com.flowcortex.notification.api.NotificationRequested;
import com.flowcortex.profile.api.ProfileAvatars;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.LocalizedStatusException;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.api.PublishedWorkflows;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

class PostServiceTest {

    /** 01:30 on the 24th in Vietnam. */
    private static final Instant NOW = Instant.parse("2026-12-23T18:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    private final PostRepository posts = mock(PostRepository.class);
    private final ReplyRepository replyRows = mock(ReplyRepository.class);
    private final MemberRepository members = mock(MemberRepository.class);
    private final RelationRepository relations = mock(RelationRepository.class);
    private final MediaJobs media = mock(MediaJobs.class);
    private final ProfileAvatars avatars = mock(ProfileAvatars.class);
    private final PublishedWorkflows workflows = mock(PublishedWorkflows.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CommunityProperties properties = new CommunityProperties(true, 1, 1, 1, 1);
    private final RateLimiters limiters = new RateLimiters(List.of(new CommunityConfig().communityPostLimit(properties),
            new CommunityConfig().communityReplyLimit(properties)), new InMemoryRateLimitStore(clock),
            mock(RateLimitTelemetry.class));
    private final PostAccess access = new PostAccess(posts, members, relations, transactions);
    private final PostNotices notices = new PostNotices(members, posts, relations, events, clock);
    private final PostService service = new PostService(posts, access, new PostImages(media, "media"), notices, avatars,
            workflows, limiters, transactions, clock);
    private final ReplyService replies = new ReplyService(replyRows, access, notices, avatars, limiters, clock);

    private final UUID caller = UUID.randomUUID();
    private final UUID author = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();
    private final UUID workflowId = UUID.randomUUID();

    @BeforeEach
    void anotherMembersPost() {
        when(members.isListed(caller)).thenReturn(true);
        when(members.nameShownTo(author, caller)).thenReturn(Optional.of("Ben"));
        when(posts.find(postId, caller)).thenReturn(Optional.of(post(postId, author, null, 0)));
        when(posts.like(postId, caller, NOW)).thenReturn(true);
        when(posts.claimLikeNotice(postId, caller, TODAY)).thenReturn(true);
        when(posts.likeNoticesOn(postId, TODAY)).thenReturn(1);
        when(replyRows.insert(any(), eq(postId), eq(caller), anyString(), eq(NOW))).thenReturn(true);
    }

    private static Post post(UUID id, UUID author, UUID workflow, long rank) {
        return new Post(id, author, "ann", "Ann", "Hello", workflow, NOW, null, 2, 1, false, false, NOW, rank);
    }

    private static UploadRejectedException refusedUpload() {
        return new UploadRejectedException("uploadIds", new LocalizedMessage("upload.attachmentNotImage"));
    }

    @Test
    void aPostIsWrittenOnlyOnceItsImagesAreKept() {
        UUID upload = UUID.randomUUID();
        when(media.keepProfileImage(eq(caller), eq(upload), anyString())).thenAnswer(call ->
                new KeptImage("media", call.getArgument(2), "image/png", 9, 40, 30));
        when(posts.find(any(), eq(caller))).thenAnswer(call ->
                Optional.of(post(call.getArgument(0), caller, null, 0)));

        assertThat(service.create(caller, " Hi\u0000 there\n", List.of(upload), null).own()).isTrue();

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        InOrder order = inOrder(media, posts);
        order.verify(media).keepProfileImage(eq(caller), eq(upload), key.capture());
        order.verify(media).confirmProfileImages(List.of(key.getValue()));
        order.verify(posts).insert(any(), eq(caller), eq("Hi there"), eq(null), eq(NOW));
        assertThat(key.getValue()).startsWith("profile/community/").doesNotContain(caller.toString());
        verify(media, never()).releaseProfileImages(any());
    }

    @Test
    void aPostWhoseImagesCannotBeKeptIsNotWritten() {
        keepsUploads();
        doThrow(new IllegalStateException("store down")).when(media).confirmProfileImages(any());

        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(UUID.randomUUID()), null))
                .hasMessage("store down");

        verify(posts, never()).insert(any(), any(), any(), any(), any());
        verify(media).releaseProfileImages(any());
    }

    @Test
    void aFailedWriteLetsItsImagesExpire() {
        keepsUploads();
        doThrow(new IllegalStateException("write failed")).when(posts).insertImages(any());

        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(UUID.randomUUID()), null))
                .hasMessage("write failed");

        verify(media).releaseProfileImages(any());
    }

    @Test
    void aWriteThatWentThroughDespiteItsErrorKeepsItsImages() {
        keepsUploads();
        doThrow(new IllegalStateException("answer lost")).when(transactions).commit(any());
        when(posts.images(any())).thenAnswer(call -> Map.of(call.<Set<UUID>>getArgument(0).iterator().next(),
                List.of(new PostImage(UUID.randomUUID(), postId, "profile/community/x", "image/png", 40, 30))));

        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(UUID.randomUUID()), null))
                .hasMessage("answer lost");

        verify(media, never()).releaseProfileImages(any());
    }

    private void keepsUploads() {
        when(media.keepProfileImage(any(), any(), anyString())).thenAnswer(call ->
                new KeptImage("media", call.getArgument(2), "image/png", 9, 40, 30));
    }

    @Test
    void aRefusedImageOrAFailedWriteConfirmsNothing() {
        UUID upload = UUID.randomUUID();
        when(media.keepProfileImage(any(), any(), anyString())).thenThrow(refusedUpload());

        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(upload), null))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("COMMUNITY_IMAGE_REFUSED"));

        verify(posts, never()).insert(any(), any(), any(), any(), any());
        verify(media, never()).confirmProfileImages(any());
    }

    @Test
    void postingNeedsAPageAPublishedWorkflowAndBudget() {
        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(), workflowId))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("COMMUNITY_WORKFLOW_UNAVAILABLE"));

        when(posts.find(any(), eq(caller))).thenReturn(Optional.of(post(postId, caller, null, 0)));
        service.create(caller, "Hi", List.of(), null);
        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(), null))
                .isInstanceOf(CommunityRateLimitedException.class);

        when(members.isListed(caller)).thenReturn(false);
        assertThatThrownBy(() -> service.create(caller, "Hi", List.of(), null))
                .isInstanceOfSatisfying(UnprocessableEntityException.class,
                        e -> assertThat(e.getCode()).isEqualTo("COMMUNITY_PROFILE_REQUIRED"));
    }

    @Test
    void aWorkflowNoLongerPublishedLosesItsNameAndId() {
        when(posts.find(postId, caller)).thenReturn(Optional.of(post(postId, author, workflowId, 0)));
        when(workflows.names(Set.of(workflowId))).thenReturn(Map.of(workflowId, "Dub a clip"), Map.of());

        assertThat(service.get(postId, caller).workflow())
                .isEqualTo(new PostService.AttachedWorkflow(workflowId, "Dub a clip"));
        assertThat(service.get(postId, caller).workflow()).isEqualTo(new PostService.AttachedWorkflow(null, null));
    }

    @Test
    void imagesAreHandedOutAsSignedLinks() {
        PostImage image = new PostImage(UUID.randomUUID(), postId, "profile/community/x", "image/jpeg", 40, 30);
        when(posts.images(List.of(postId))).thenReturn(Map.of(postId, List.of(image)));
        when(media.presignedGet("media", "profile/community/x", "post-" + image.id() + ".jpg"))
                .thenReturn(new MediaDownload("https://store/x", NOW));

        assertThat(service.get(postId, caller).images())
                .containsExactly(new PostService.Image(image.id(), "https://store/x", 40, 30));
    }

    @Test
    void onlyTheAuthorEditsOrDeletes() {
        assertThatThrownBy(() -> service.edit(caller, postId, "Mine now")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(caller, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> replies.delete(caller, postId, UUID.randomUUID()))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(media);
    }

    @Test
    void aDeletedPostReleasesItsImagesAndAStoreFailureDoesNotUndoIt() {
        PostImage image = new PostImage(UUID.randomUUID(), postId, "profile/community/x", "image/png", 40, 30);
        when(posts.images(Set.of(postId))).thenReturn(Map.of(postId, List.of(image)));
        when(posts.delete(postId, caller)).thenReturn(true);
        doThrow(new IllegalStateException("store down")).when(media).releaseProfileImages(any());

        service.delete(caller, postId);

        verify(media).releaseProfileImages(List.of("profile/community/x"));
    }

    @Test
    void likesOfADayShareOneGrowingNotification() {
        service.like(caller, postId);
        when(posts.likeNoticesOn(postId, TODAY)).thenReturn(3);
        service.like(caller, postId);

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events, times(2)).publishEvent(published.capture());
        GroupedNotification first = (GroupedNotification) published.getAllValues().get(0);
        GroupedNotification third = (GroupedNotification) published.getAllValues().get(1);
        assertThat(first.notification().args()).containsExactly("Ben");
        assertThat(first.notification().link()).isEqualTo("/community/posts/" + postId);
        assertThat(third.size()).isEqualTo(3);
        assertThat(third.notification().args()).containsExactly("Ben", 2);
        assertThat(third.notification().id()).isEqualTo(first.notification().id());
    }

    @Test
    void anAuthorWhoMayNotSeeTheMemberIsToldNothing() {
        when(members.nameShownTo(author, caller)).thenReturn(Optional.empty());

        service.like(caller, postId);
        replies.add(caller, postId, "Nice");

        verify(posts).like(postId, caller, NOW);
        verify(replyRows).insert(any(), eq(postId), eq(caller), eq("Nice"), eq(NOW));
        verifyNoInteractions(events);
    }

    @Test
    void ownLikesAndRepliesNotifyNobodyAndTakeNoPairLock() {
        when(posts.find(postId, caller)).thenReturn(Optional.of(post(postId, caller, null, 0)));

        service.like(caller, postId);
        replies.add(caller, postId, "Me again");

        verifyNoInteractions(events, relations);
    }

    @Test
    void aReplyTellsTheAuthorOnceAndIsLimited() {
        UUID reply = replies.add(caller, postId, "Nice");

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(published.capture());
        NotificationRequested notice = (NotificationRequested) published.getValue();
        assertThat(notice.id()).isEqualTo(reply);
        assertThat(notice.memberId()).isEqualTo(author);
        assertThatThrownBy(() -> replies.add(caller, postId, "Again"))
                .isInstanceOf(CommunityRateLimitedException.class);
    }

    @Test
    void aBlockMadeMeanwhileStopsTheLikeAndTheReply() {
        when(relations.blockedEitherWay(caller, author)).thenReturn(true);

        assertThatThrownBy(() -> service.like(caller, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> replies.add(caller, postId, "Hi")).isInstanceOf(NotFoundException.class);

        verify(relations, times(2)).lockPair(caller, author);
        verify(posts, never()).like(any(), any(), any());
        verifyNoInteractions(replyRows, events);
    }

    @Test
    void theNextPopularPageCountsAsTheFirstOneDid() {
        Post first = post(UUID.randomUUID(), author, null, 7);
        when(posts.popular(eq(caller), any(), any(), any(), anyInt())).thenReturn(List.of(first, first), List.of());

        String cursor = service.feed(caller, FeedSort.POPULAR, null, 1).nextCursor();
        service.feed(caller, FeedSort.POPULAR, cursor, 1);

        verify(posts).popular(caller, NOW.minus(Duration.ofDays(30)), NOW, null, 2);
        verify(posts).popular(caller, NOW.minus(Duration.ofDays(30)), NOW,
                new PopularPosition(7, NOW, first.id()), 2);
        assertThatThrownBy(() -> service.feed(caller, FeedSort.NEWEST, cursor, 1))
                .isInstanceOf(LocalizedStatusException.class);
    }

    @Test
    void theOtherSortsReadTheirOwnList() {
        service.feed(caller, FeedSort.NEWEST, null, 20);
        service.feed(caller, FeedSort.FOLLOWING, null, 20);
        service.feed(caller, FeedSort.SAVED, null, 20);

        verify(posts).newest(caller, false, null, null, 21);
        verify(posts).newest(caller, true, null, null, 21);
        verify(posts).saved(caller, null, null, 21);
    }

    @Test
    void aPostTheCallerMayNotSeeTakesNoLikeSaveOrReply() {
        when(posts.find(postId, caller)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.like(caller, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.save(caller, postId)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> replies.add(caller, postId, "Hi")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> replies.list(postId, caller, null, 20)).isInstanceOf(NotFoundException.class);
        service.unlike(caller, postId);
        service.unsave(caller, postId);

        verify(posts).unlike(postId, caller);
        verify(posts).unsave(postId, caller);
    }
}
