package com.flowcortex.community.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.flowcortex.community.application.CommunityConfig;
import com.flowcortex.community.application.CommunityProperties;
import com.flowcortex.community.application.CommunityRateLimitedException;
import com.flowcortex.community.application.CursorPage;
import com.flowcortex.community.application.FeedSort;
import com.flowcortex.community.application.MemberProfileService;
import com.flowcortex.community.application.MemberProfileService.MemberLine;
import com.flowcortex.community.application.MemberProfileService.OwnSettings;
import com.flowcortex.community.application.MemberProfileService.ProfileView;
import com.flowcortex.community.application.MemberProfileService.Stats;
import com.flowcortex.community.application.PostService;
import com.flowcortex.community.application.PostService.AttachedWorkflow;
import com.flowcortex.community.application.PostService.Author;
import com.flowcortex.community.application.PostService.Image;
import com.flowcortex.community.application.PostService.PostView;
import com.flowcortex.community.application.RelationService;
import com.flowcortex.community.application.ReplyService;
import com.flowcortex.community.application.ReplyService.ReplyView;
import com.flowcortex.community.application.ReportQueueService;
import com.flowcortex.community.application.ReportQueueService.ReasonCount;
import com.flowcortex.community.application.ReportQueueService.ReportedView;
import com.flowcortex.community.application.ReportService;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.community.infrastructure.ReportRepository.ReportedContent;
import com.flowcortex.profile.api.ProfileAvatars.Avatar;
import com.flowcortex.shared.ratelimit.InMemoryRateLimitStore;
import com.flowcortex.shared.ratelimit.RateLimitDefinition;
import com.flowcortex.shared.ratelimit.RateLimitTelemetry;
import com.flowcortex.shared.ratelimit.RateLimiters;
import com.flowcortex.shared.web.NotFoundException;
import com.flowcortex.shared.web.PageView;
import com.flowcortex.user.api.CurrentUser;
import com.flowcortex.user.api.UserDirectory;
import com.flowcortex.workflow.api.PublishedWorkflows.PublishedWorkflow;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

class CommunityWebControllersTest {

    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    private final UserDirectory userDirectory = mock(UserDirectory.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CommunityProperties props = new CommunityProperties(true, 10, 1, 10, 10);
    private final RateLimiters limiters = new RateLimiters(
            List.of(new RateLimitDefinition(CommunityConfig.VISITOR_READ, props.visitorReadsPerMinute(),
                    Duration.ofMinutes(1))),
            new InMemoryRateLimitStore(clock), mock(RateLimitTelemetry.class));
    private final CommunityCaller caller = new CommunityCaller(userDirectory, limiters);

    private final UUID userId = UUID.randomUUID();
    private final Jwt jwt = mock(Jwt.class);

    @BeforeEach
    void setUp() {
        when(jwt.getSubject()).thenReturn(userId.toString());
        when(userDirectory.findById(userId)).thenReturn(Optional.of(
                new CurrentUser(userId, userId, "u@example.com", "User", "MEMBER", "ACTIVE", true, false)));
    }

    @Test
    void communityCallerResolvesMemberEnforcesVisitorLimitAndRejectsMissingAccount() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.1");

        assertThat(caller.require(jwt)).isEqualTo(userId);
        assertThat(caller.viewer(jwt, request)).isEqualTo(userId);
        assertThat(caller.viewer(null, request)).isNull();
        assertThatThrownBy(() -> caller.viewer(null, request))
                .isInstanceOf(CommunityRateLimitedException.class);

        when(userDirectory.findById(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> caller.require(jwt)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void postsControllerMapsFeedCrudLikesAndSaves() {
        PostService posts = mock(PostService.class);
        CommunityPostsController controller = new CommunityPostsController(posts, caller);

        UUID postId = UUID.randomUUID();
        UUID imageId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        PostView withWorkflow = new PostView(postId, new Author("ann", "Ann", true), true, "Hello",
                NOW, NOW.plusSeconds(5), List.of(new Image(imageId, "https://img", 40, 30)),
                new AttachedWorkflow(workflowId, "Flow"), 3L, 1L, true, false);
        PostView plain = new PostView(postId, new Author("ann", "Ann", false), false, "Plain",
                NOW, null, List.of(), null, 0L, 0L, false, true);

        when(posts.feed(userId, FeedSort.POPULAR, "c1", 10))
                .thenReturn(new CursorPage<>(List.of(withWorkflow, plain), "c2"));
        var page = controller.list(jwt, "popular", "c1", 10);
        assertThat(page.nextCursor()).isEqualTo("c2");
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().getFirst().workflow().name()).isEqualTo("Flow");
        assertThat(page.items().get(1).workflow()).isNull();

        when(posts.create(userId, "Hi", List.of(), null)).thenReturn(plain);
        assertThat(controller.create(jwt, new CommunityPostsController.NewCommunityPost("Hi", null, null)).body())
                .isEqualTo("Plain");

        UUID uploadId = UUID.randomUUID();
        when(posts.create(userId, "With img", List.of(uploadId), workflowId)).thenReturn(withWorkflow);
        assertThat(controller.create(jwt, new CommunityPostsController.NewCommunityPost("With img",
                List.of(uploadId), workflowId)).images()).hasSize(1);

        when(posts.get(postId, userId)).thenReturn(withWorkflow);
        assertThat(controller.get(jwt, postId).id()).isEqualTo(postId);

        when(posts.edit(userId, postId, "Edited")).thenReturn(withWorkflow);
        assertThat(controller.edit(jwt, postId, new CommunityPostsController.CommunityPostText("Edited")).id())
                .isEqualTo(postId);

        controller.delete(jwt, postId);
        controller.like(jwt, postId);
        controller.unlike(jwt, postId);
        controller.save(jwt, postId);
        controller.unsave(jwt, postId);

        verify(posts).delete(userId, postId);
        verify(posts).like(userId, postId);
        verify(posts).unlike(userId, postId);
        verify(posts).save(userId, postId);
        verify(posts).unsave(userId, postId);
    }

    @Test
    void membersOwnRepliesReportsAndAdminControllersDelegateAndMapResponses() {
        MemberProfileService profiles = mock(MemberProfileService.class);
        RelationService relations = mock(RelationService.class);
        CommunityMembersController membersController = new CommunityMembersController(profiles, relations, caller);
        OwnCommunityController ownController = new OwnCommunityController(profiles, relations, caller);
        MockHttpServletRequest request = new MockHttpServletRequest();

        ProfileView withStats = new ProfileView("ann", "Ann", "Bio", YearMonth.of(2026, 12), true, false,
                true, false, true, new Stats(5L, 3L, 2L));
        ProfileView withoutStats = new ProfileView("ben", "Ben", "", YearMonth.of(2026, 12), false, true,
                false, false, true, null);
        when(profiles.view("ann", userId)).thenReturn(withStats);
        when(profiles.view("ben", userId)).thenReturn(withoutStats);

        var annResp = membersController.get(jwt, "ann", request);
        assertThat(annResp.followerCount()).isEqualTo(5L);
        assertThat(membersController.get(jwt, "ben", request).followerCount()).isNull();

        when(profiles.avatar("ann", userId))
                .thenReturn(new Avatar("image/png", 4L, new ByteArrayInputStream(new byte[] {1, 2, 3, 4})));
        var avatarResp = membersController.avatar(jwt, "ann", request);
        assertThat(avatarResp.getHeaders().getContentLength()).isEqualTo(4L);

        UUID wfId = UUID.randomUUID();
        when(profiles.workflows("ann", userId, null, 20))
                .thenReturn(new CursorPage<>(List.of(new PublishedWorkflow(wfId, "Demo", NOW)), null));
        assertThat(membersController.workflows(jwt, "ann", null, 20, request).items()).hasSize(1);

        MemberLine line = new MemberLine("bob", "Bob", true, true, false, true);
        when(profiles.members(Side.FOLLOWERS, "ann", userId, null, 20))
                .thenReturn(new CursorPage<>(List.of(line), null));
        when(profiles.members(Side.FOLLOWING, "ann", userId, null, 20))
                .thenReturn(new CursorPage<>(List.of(line), null));
        assertThat(membersController.followers(jwt, "ann", null, 20, request).items()).hasSize(1);
        assertThat(membersController.following(jwt, "ann", null, 20, request).items()).hasSize(1);

        membersController.follow(jwt, "ann");
        membersController.unfollow(jwt, "ann");
        UUID blockId = UUID.randomUUID();
        when(relations.block(userId, "ann")).thenReturn(new Block(blockId, "ann", "Ann", NOW));
        assertThat(membersController.block(jwt, "ann").id()).isEqualTo(blockId);

        when(profiles.ownSettings(userId)).thenReturn(new OwnSettings("me", true, false, "hi"));
        assertThat(ownController.get(jwt).username()).isEqualTo("me");
        when(profiles.saveSettings(userId, true, true, "new")).thenReturn(new OwnSettings("me", true, true, "new"));
        assertThat(ownController.save(jwt, new OwnCommunityController.SaveCommunityProfile(true, true, "new"))
                .openToVisitors()).isTrue();
        when(relations.blocks(userId, null, 20))
                .thenReturn(new CursorPage<>(List.of(new Block(blockId, "ann", "Ann", NOW)), null));
        assertThat(ownController.blocks(jwt, null, 20).items()).hasSize(1);
        ownController.unblock(jwt, blockId);
        verify(relations).unblock(userId, blockId);

        ReplyService replyService = mock(ReplyService.class);
        CommunityRepliesController repliesController = new CommunityRepliesController(replyService, caller);
        UUID postId = UUID.randomUUID();
        UUID replyId = UUID.randomUUID();
        when(replyService.list(postId, userId, null, 20)).thenReturn(new CursorPage<>(
                List.of(new ReplyView(replyId, new Author("ann", "Ann", false), true, "Nice", NOW)), null));
        assertThat(repliesController.list(jwt, postId, null, 20).items()).hasSize(1);
        when(replyService.add(userId, postId, "Hey")).thenReturn(replyId);
        assertThat(repliesController.create(jwt, postId, new CommunityRepliesController.CommunityReplyText("Hey")).id())
                .isEqualTo(replyId);
        repliesController.delete(jwt, postId, replyId);
        verify(replyService).delete(userId, postId, replyId);

        ReportService reportService = mock(ReportService.class);
        CommunityReportsController reportsController = new CommunityReportsController(reportService, caller);
        var reportReq = new CommunityReportsController.CommunityReportRequest("spam", "ads");
        reportsController.reportPost(jwt, postId, reportReq);
        reportsController.reportReply(jwt, postId, replyId, reportReq);
        verify(reportService).reportPost(userId, postId, "spam", "ads");
        verify(reportService).reportReply(userId, postId, replyId, "spam", "ads");

        ReportQueueService queue = mock(ReportQueueService.class);
        AdminCommunityReportsController adminController = new AdminCommunityReportsController(queue, caller);
        ReportedView reportedView = new ReportedView(
                new ReportedContent(Kind.POST, postId, "ann", "Ann", "Spam", false, 2L, NOW),
                List.of(new Image(UUID.randomUUID(), "https://img", 10, 10)),
                List.of(new ReasonCount("spam", 2L)), List.of("ads"));
        when(queue.list(true, 0, 20)).thenReturn(new PageView<>(List.of(reportedView), 0, 20, 1L));
        var adminPage = adminController.list(0, 20, "open");
        assertThat(adminPage.items()).hasSize(1);
        assertThat(adminPage.items().getFirst().kind()).isEqualTo("post");

        adminController.hide(jwt, "post", postId);
        adminController.restore("reply", replyId);
        adminController.dismiss(jwt, "post", postId);
        verify(queue).hide(userId, Kind.POST, postId);
        verify(queue).restore(Kind.REPLY, replyId);
        verify(queue).dismiss(userId, Kind.POST, postId);
    }

    @Test
    void visibleTextValidatorRejectsWhitespaceControlAndFormatOnlyStrings() {
        VisibleText.Validator validator = new VisibleText.Validator();

        assertThat(validator.isValid(null, null)).isTrue();
        assertThat(validator.isValid("Hello", null)).isTrue();
        assertThat(validator.isValid("   \t\n ", null)).isFalse();
        assertThat(validator.isValid("\u00A0\u200B\u0007", null)).isFalse();
    }
}
