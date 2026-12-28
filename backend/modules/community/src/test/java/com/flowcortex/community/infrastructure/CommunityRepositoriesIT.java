package com.flowcortex.community.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.community.infrastructure.MemberRepository.ListedMember;
import com.flowcortex.community.infrastructure.MemberRepository.Member;
import com.flowcortex.community.infrastructure.MemberRepository.Side;
import com.flowcortex.community.infrastructure.PostRepository.PopularPosition;
import com.flowcortex.community.infrastructure.PostRepository.Post;
import com.flowcortex.community.infrastructure.PostRepository.PostImage;
import com.flowcortex.community.infrastructure.ProfileSettingsRepository.ProfileSettings;
import com.flowcortex.community.infrastructure.RelationRepository.Block;
import com.flowcortex.community.infrastructure.ReplyRepository.Reply;
import com.flowcortex.community.infrastructure.ReportRepository.Changed;
import com.flowcortex.community.infrastructure.ReportRepository.Kind;
import com.flowcortex.community.infrastructure.ReportRepository.ReportLine;
import com.flowcortex.community.infrastructure.ReportRepository.ReportedContent;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Real Postgres verification of community repositories and {@link MemberVisibility} against the Flyway-migrated
 * schema using one JVM-scoped container.
 */
class CommunityRepositoriesIT {

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    private static NamedParameterJdbcTemplate jdbc;
    private static TransactionTemplate tx;
    private static ProfileSettingsRepository profileSettings;
    private static MemberRepository members;
    private static RelationRepository relations;
    private static PostRepository posts;
    private static ReplyRepository replies;
    private static ReportRepository reports;

    static {
        POSTGRES.start();
    }

    @BeforeAll
    static void migrateSchema() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        String migrationsDir = System.getProperty("flowcortex.migrations.dir");
        Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource)
                .locations("filesystem:" + migrationsDir)
                .load()
                .migrate();
        jdbc = new NamedParameterJdbcTemplate(dataSource);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        profileSettings = new ProfileSettingsRepository(jdbc);
        members = new MemberRepository(jdbc);
        relations = new RelationRepository(jdbc);
        posts = new PostRepository(jdbc);
        replies = new ReplyRepository(jdbc);
        reports = new ReportRepository(jdbc);
    }

    private record SeedUser(UUID id, String username, String name) {
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static SeedUser createUser(String displayName, boolean profileEnabled, boolean openToVisitors) {
        UUID id = UUID.randomUUID();
        String suffix = id.toString().replace("-", "").substring(0, 12);
        String username = "u" + suffix;
        Instant at = now();
        jdbc.update("INSERT INTO app_user (id, owner_id, email, password_hash, name, username, email_confirmed_at,"
                + " role, status, failed_login_attempts, has_password, created_at, updated_at)"
                + " VALUES (:id, :id, :email, 'hash', :name, :username, :now, 'MEMBER', 'ACTIVE', 0, true, :now, :now)",
                new MapSqlParameterSource("id", id)
                        .addValue("email", "user-" + suffix + "@example.com")
                        .addValue("name", displayName)
                        .addValue("username", username)
                        .addValue("now", Timestamp.from(at)));
        if (profileEnabled) {
            profileSettings.save(id, new ProfileSettings(true, openToVisitors, "Bio " + displayName), at);
        }
        return new SeedUser(id, username, displayName);
    }

    private static void setPrivacy(UUID userId, String profile, String activity, String stats) {
        String json = "{\"profile\":\"" + profile + "\",\"activity\":\"" + activity + "\",\"stats\":\"" + stats + "\"}";
        jdbc.update("INSERT INTO account_preference (user_id, ui, privacy, updated_at)"
                + " VALUES (:user, '{}'::jsonb, CAST(:privacy AS jsonb), now())"
                + " ON CONFLICT (user_id) DO UPDATE SET privacy = EXCLUDED.privacy, updated_at = EXCLUDED.updated_at",
                new MapSqlParameterSource("user", userId).addValue("privacy", json));
    }

    @Test
    void profileSettingsDefaultPrivateAndUpsert() {
        SeedUser user = createUser("Settings User", false, false);

        assertThat(profileSettings.find(user.id())).isEqualTo(new ProfileSettings(false, false, ""));

        Instant t1 = now();
        profileSettings.save(user.id(), new ProfileSettings(true, true, "First bio"), t1);
        assertThat(profileSettings.find(user.id())).isEqualTo(new ProfileSettings(true, true, "First bio"));

        profileSettings.save(user.id(), new ProfileSettings(true, false, "Updated bio"), t1.plusSeconds(10));
        assertThat(profileSettings.find(user.id())).isEqualTo(new ProfileSettings(true, false, "Updated bio"));
    }

    @Test
    void memberVisibilityListsCountsAndBlockableTargetsRespectPrivacyAndBlocks() {
        SeedUser alice = createUser("Alice", true, true);
        SeedUser bob = createUser("Bob", true, false);
        SeedUser carol = createUser("Carol", true, false);
        SeedUser hidden = createUser("Hidden", true, false);
        SeedUser off = createUser("Off", false, false);

        setPrivacy(alice.id(), "everyone", "everyone", "show");
        setPrivacy(bob.id(), "followers", "followers", "show");
        setPrivacy(carol.id(), "everyone", "everyone", "show");
        setPrivacy(hidden.id(), "only_me", "only_me", "hide");

        assertThat(members.findVisible(alice.username(), null)).isPresent();
        assertThat(members.findVisible(carol.username(), null)).isEmpty();
        assertThat(members.findVisible(carol.username(), alice.id())).isPresent();
        assertThat(members.findVisible(bob.username(), alice.id())).isEmpty();
        assertThat(members.findVisible(hidden.username(), alice.id())).isEmpty();
        assertThat(members.findVisible(hidden.username(), hidden.id())).isPresent();
        assertThat(members.isListed(alice.id())).isTrue();
        assertThat(members.isListed(hidden.id())).isFalse();
        assertThat(members.isListed(off.id())).isFalse();

        assertThat(members.displayName(alice.id())).contains("Alice");
        assertThat(members.nameShownTo(carol.id(), alice.id())).contains("Alice");
        assertThat(members.nameShownTo(alice.id(), hidden.id())).isEmpty();

        Instant t1 = now().minusSeconds(30);
        Instant t2 = now().minusSeconds(20);
        Instant t3 = now().minusSeconds(10);
        relations.insertFollow(alice.id(), bob.id(), t1);
        relations.insertFollow(bob.id(), alice.id(), t2);
        relations.insertFollow(carol.id(), alice.id(), t3);
        relations.insertFollow(hidden.id(), alice.id(), t3.plusSeconds(5));

        Member bobSeenByAlice = members.findVisible(bob.username(), alice.id()).orElseThrow();
        assertThat(bobSeenByAlice.following()).isTrue();
        assertThat(bobSeenByAlice.liveFollower()).isTrue();
        assertThat(bobSeenByAlice.followsViewer()).isTrue();

        // Bob follows Carol, while Bob is followers-only -> Carol cannot view Bob's page but can block Bob.
        relations.insertFollow(bob.id(), carol.id(), t3);
        assertThat(members.findVisible(bob.username(), carol.id())).isEmpty();
        assertThat(members.findBlockable(bob.username(), carol.id()))
                .contains(new MemberRepository.Target(bob.id(), bob.username(), "Bob"));

        assertThat(members.count(Side.FOLLOWERS, alice.id(), alice.id())).isEqualTo(2L);
        assertThat(members.count(Side.FOLLOWING, alice.id(), alice.id())).isEqualTo(1L);

        List<ListedMember> page1 = members.list(Side.FOLLOWERS, alice.id(), alice.id(), null, null, 1);
        assertThat(page1).hasSize(1);
        assertThat(page1.getFirst().userId()).isEqualTo(carol.id());

        List<ListedMember> page2 = members.list(Side.FOLLOWERS, alice.id(), alice.id(),
                page1.getFirst().followedAt(), page1.getFirst().followId(), 5);
        assertThat(page2).extracting(ListedMember::userId).containsExactly(bob.id());

        List<ListedMember> following = members.list(Side.FOLLOWING, alice.id(), alice.id(), null, null, 5);
        assertThat(following).extracting(ListedMember::userId).containsExactly(bob.id());
    }

    @Test
    void relationRepositoryHandlesLocksFollowsBlocksPaginationAndNotices() {
        SeedUser one = createUser("One", true, false);
        SeedUser two = createUser("Two", true, false);
        SeedUser three = createUser("Three", true, false);

        tx.executeWithoutResult(status -> {
            relations.lockPair(one.id(), two.id());
            relations.lockPair(two.id(), one.id());
            relations.lockNotices(one.id());
        });

        Instant t1 = now().minusSeconds(20);
        Instant t2 = now().minusSeconds(10);
        assertThat(relations.insertFollow(one.id(), two.id(), t1)).isTrue();
        assertThat(relations.insertFollow(one.id(), two.id(), t1)).isFalse();
        assertThat(relations.insertFollow(two.id(), one.id(), t2)).isTrue();

        // Turn off two's page; deleteFollow still removes via community_account.
        profileSettings.save(two.id(), new ProfileSettings(false, false, ""), now());
        relations.deleteFollow(one.id(), two.username());
        assertThat(relations.insertFollow(one.id(), two.id(), t2)).isTrue();

        relations.deleteFollowsBetween(one.id(), two.id());
        assertThat(relations.insertFollow(two.id(), one.id(), t2)).isTrue();

        assertThat(relations.blockedEitherWay(one.id(), two.id())).isFalse();
        Block firstBlock = relations.block(one.id(), two.id(), two.username(), two.name(), t1);
        Block sameBlock = relations.block(one.id(), two.id(), "changed", "Changed", t2);
        assertThat(sameBlock.id()).isEqualTo(firstBlock.id());
        assertThat(relations.blockedEitherWay(one.id(), two.id())).isTrue();
        assertThat(relations.blockedEitherWay(two.id(), one.id())).isTrue();

        Block secondBlock = relations.block(one.id(), three.id(), three.username(), three.name(), t2);
        List<Block> blockPage1 = relations.blocks(one.id(), null, null, 1);
        assertThat(blockPage1).extracting(Block::id).containsExactly(secondBlock.id());
        List<Block> blockPage2 = relations.blocks(one.id(), blockPage1.getFirst().createdAt(),
                blockPage1.getFirst().id(), 5);
        assertThat(blockPage2).extracting(Block::id).containsExactly(firstBlock.id());

        assertThat(relations.deleteBlock(two.id(), firstBlock.id())).isFalse();
        assertThat(relations.deleteBlock(one.id(), firstBlock.id())).isTrue();
        assertThat(relations.blockedEitherWay(one.id(), two.id())).isFalse();

        LocalDate day1 = LocalDate.of(2026, 12, 23);
        LocalDate day2 = LocalDate.of(2026, 12, 24);
        assertThat(relations.claimNotice(one.id(), two.id(), day1)).isTrue();
        assertThat(relations.claimNotice(one.id(), two.id(), day1)).isFalse();
        assertThat(relations.noticesOn(one.id(), day1)).isEqualTo(1);
        assertThat(relations.claimNotice(one.id(), two.id(), day2)).isTrue();
        assertThat(relations.noticesOn(one.id(), day2)).isEqualTo(1);
    }

    @Test
    void postAndReplyRepositoriesCoverFeedsImagesLikesSavesEditsAndDeletions() {
        SeedUser author = createUser("Author", true, false);
        SeedUser fan = createUser("Fan", true, false);
        SeedUser stranger = createUser("Stranger", true, false);

        Instant t1 = now().minusSeconds(60);
        Instant t2 = now().minusSeconds(30);
        Instant t3 = now().minusSeconds(10);
        relations.insertFollow(fan.id(), author.id(), t1);

        UUID post1 = UUID.randomUUID();
        UUID post2 = UUID.randomUUID();
        UUID strangerPost = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();

        posts.insert(post1, author.id(), "First post", workflowId, t1);
        posts.insert(post2, author.id(), "Second post", null, t2);
        posts.insert(strangerPost, stranger.id(), "Stranger post", null, t3);

        assertThat(posts.images(List.of())).isEmpty();
        PostImage img1 = new PostImage(UUID.randomUUID(), post1, "profile/community/1", "image/png", 100, 80);
        PostImage img2 = new PostImage(UUID.randomUUID(), post1, "profile/community/2", "image/jpeg", 200, 120);
        posts.insertImages(List.of(img1, img2));
        assertThat(posts.images(List.of(post1, post2)).get(post1)).containsExactly(img1, img2);

        assertThat(posts.like(post1, fan.id(), t2)).isTrue();
        assertThat(posts.like(post1, fan.id(), t2)).isFalse();
        assertThat(posts.like(post1, stranger.id(), t2.plusSeconds(1))).isTrue();
        assertThat(posts.like(post2, fan.id(), t2.plusSeconds(2))).isTrue();

        posts.save(post1, fan.id(), t2);
        posts.save(post2, fan.id(), t3);

        UUID reply1 = UUID.randomUUID();
        UUID reply2 = UUID.randomUUID();
        assertThat(replies.insert(reply1, post1, fan.id(), "First reply", t2)).isTrue();
        assertThat(replies.insert(reply2, post1, author.id(), "Author reply", t3)).isTrue();
        assertThat(replies.insert(UUID.randomUUID(), UUID.randomUUID(), fan.id(), "Missing post", t3)).isFalse();

        List<Reply> replyPage1 = replies.list(post1, fan.id(), null, null, 1);
        assertThat(replyPage1).extracting(Reply::id).containsExactly(reply1);
        List<Reply> replyPage2 = replies.list(post1, fan.id(), replyPage1.getFirst().createdAt(),
                replyPage1.getFirst().id(), 5);
        assertThat(replyPage2).extracting(Reply::id).containsExactly(reply2);
        assertThat(replies.find(reply1, post1, fan.id())).isPresent();
        assertThat(replies.find(reply1, post2, fan.id())).isEmpty();

        Post loaded = posts.find(post1, fan.id()).orElseThrow();
        assertThat(loaded.likes()).isEqualTo(2L);
        assertThat(loaded.replies()).isEqualTo(2L);
        assertThat(loaded.liked()).isTrue();
        assertThat(loaded.saved()).isTrue();
        assertThat(loaded.workflowId()).isEqualTo(workflowId);

        List<Post> followingFeed = posts.newest(fan.id(), true, null, null, 10);
        assertThat(followingFeed).extracting(Post::id).containsExactly(post2, post1);
        List<Post> nextFollowing = posts.newest(fan.id(), true, followingFeed.getFirst().position(),
                followingFeed.getFirst().id(), 10);
        assertThat(nextFollowing).extracting(Post::id).containsExactly(post1);

        List<Post> savedPage1 = posts.saved(fan.id(), null, null, 1);
        assertThat(savedPage1).extracting(Post::id).containsExactly(post2);
        List<Post> savedPage2 = posts.saved(fan.id(), savedPage1.getFirst().position(),
                savedPage1.getFirst().id(), 5);
        assertThat(savedPage2).extracting(Post::id).containsExactly(post1);

        posts.unsave(post2, fan.id());
        assertThat(posts.saved(fan.id(), null, null, 10)).extracting(Post::id).containsExactly(post1);

        Instant since = t1.minusSeconds(10);
        Instant asOf = t3.plusSeconds(10);
        List<Post> popularTop = posts.popular(fan.id(), since, asOf, null, 10).stream()
                .filter(p -> List.of(post1, post2, strangerPost).contains(p.id()))
                .toList();
        assertThat(popularTop).extracting(Post::id).containsExactly(post1, post2, strangerPost);

        Post topPopular = popularTop.getFirst();
        List<Post> popularAfter = posts.popular(fan.id(), since, asOf,
                new PopularPosition(topPopular.rank(), topPopular.position(), topPopular.id()), 10).stream()
                .filter(p -> List.of(post1, post2, strangerPost).contains(p.id()))
                .toList();
        assertThat(popularAfter).extracting(Post::id).containsExactly(post2, strangerPost);

        assertThat(posts.updateBody(post1, fan.id(), "Hacked", t3)).isFalse();
        assertThat(posts.updateBody(post1, author.id(), "Edited body", t3)).isTrue();
        assertThat(posts.find(post1, author.id()).orElseThrow().editedAt()).isEqualTo(t3);

        LocalDate d1 = LocalDate.of(2026, 12, 23);
        LocalDate d2 = LocalDate.of(2026, 12, 24);
        assertThat(posts.claimLikeNotice(post1, fan.id(), d1)).isTrue();
        assertThat(posts.claimLikeNotice(post1, fan.id(), d1)).isFalse();
        assertThat(posts.likeNoticesOn(post1, d1)).isEqualTo(1);
        assertThat(posts.claimLikeNotice(post1, fan.id(), d2)).isTrue();

        posts.unlike(post1, fan.id());
        assertThat(posts.find(post1, fan.id()).orElseThrow().liked()).isFalse();

        assertThat(replies.delete(reply1, post1, author.id())).isFalse();
        assertThat(replies.delete(reply1, post1, fan.id())).isTrue();

        assertThat(posts.delete(post2, fan.id())).isFalse();
        assertThat(posts.delete(post2, author.id())).isTrue();
        assertThat(posts.find(post2, author.id())).isEmpty();
    }

    @Test
    void reportRepositoryQueuesHidesRestoresAndClosesReports() {
        SeedUser author = createUser("Reported Author", true, false);
        SeedUser reporter1 = createUser("Reporter One", true, false);
        SeedUser reporter2 = createUser("Reporter Two", true, false);
        SeedUser staff = createUser("Moderator", true, false);

        Instant t1 = now().minusSeconds(30);
        Instant t2 = now().minusSeconds(20);
        Instant t3 = now().minusSeconds(10);

        UUID postId = UUID.randomUUID();
        UUID replyId = UUID.randomUUID();
        posts.insert(postId, author.id(), "Spam post", null, t1);
        replies.insert(replyId, postId, author.id(), "Spam reply", t1);

        assertThat(reports.exists(Kind.POST, postId, reporter1.id())).isFalse();
        assertThat(reports.isReported(Kind.POST, postId)).isFalse();
        assertThat(reports.lines(List.of(), true)).isEmpty();

        reports.insert(UUID.randomUUID(), Kind.POST, postId, reporter1.id(), "spam", "note 1", t2);
        reports.insert(UUID.randomUUID(), Kind.POST, postId, reporter1.id(), "scam", "duplicate ignored", t3);
        reports.insert(UUID.randomUUID(), Kind.POST, postId, reporter2.id(), "spam", null, t3);
        reports.insert(UUID.randomUUID(), Kind.REPLY, replyId, reporter1.id(), "harmful", "reply note", t3);

        assertThat(reports.exists(Kind.POST, postId, reporter1.id())).isTrue();
        assertThat(reports.isReported(Kind.POST, postId)).isTrue();
        assertThat(reports.isReported(Kind.REPLY, replyId)).isTrue();

        List<ReportedContent> openPage = reports.page(true, 100, 0).stream()
                .filter(c -> c.id().equals(postId) || c.id().equals(replyId))
                .toList();
        assertThat(openPage).hasSize(2);
        assertThat(reports.count(true)).isGreaterThanOrEqualTo(2L);

        List<ReportLine> openLines = reports.lines(List.of(postId, replyId), true);
        assertThat(openLines).hasSize(3);

        assertThat(reports.setHidden(Kind.POST, postId, true)).contains(new Changed(author.id(), postId));
        assertThat(reports.setHidden(Kind.POST, postId, true)).isEmpty();
        reports.close(Kind.POST, postId, "hidden", staff.id(), now());

        assertThat(reports.setHidden(Kind.REPLY, replyId, true)).contains(new Changed(author.id(), postId));
        reports.close(Kind.REPLY, replyId, "dismissed", staff.id(), now());

        List<ReportedContent> handledPage = reports.page(false, 100, 0).stream()
                .filter(c -> c.id().equals(postId) || c.id().equals(replyId))
                .toList();
        assertThat(handledPage).hasSize(2);
        assertThat(reports.count(false)).isGreaterThanOrEqualTo(2L);
        assertThat(reports.lines(List.of(postId, replyId), false)).hasSize(3);
        assertThat(reports.lines(List.of(postId, replyId), true)).isEmpty();

        assertThat(reports.setHidden(Kind.POST, postId, false)).contains(new Changed(author.id(), postId));
    }
}
