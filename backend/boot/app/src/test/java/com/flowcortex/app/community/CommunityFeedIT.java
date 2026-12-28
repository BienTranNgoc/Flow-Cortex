package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.workflow.api.NewWorkflowStep;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * The feed over real HTTP, Postgres and an object store. At most five posts and two replies an hour here, so a test
 * that needs more seeds rows. The database is shared: each test starts from an empty feed.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.community.enabled=true", "flowcortex.community.posts-per-hour=5",
        "flowcortex.community.replies-per-hour=2"})
@AutoConfigureTestRestTemplate
class CommunityFeedIT extends AbstractCommunityIT {

    private static final String POSTS = "/api/v1/community/posts";
    private static final Duration WAIT = Duration.ofSeconds(15);

    @BeforeEach
    void emptyFeed() {
        jdbc.update("DELETE FROM community_post");
    }

    // ---- who may do what ----

    @Test
    void everyRouteNeedsASignedInMember() {
        String one = POSTS + "/" + UUID.randomUUID();

        for (String path : List.of(POSTS, one, one + "/replies")) {
            assertThat(call(HttpMethod.GET, path, null, null).getStatusCode()).as(path)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(call(HttpMethod.POST, POSTS, null, Map.of("body", "x")).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.PUT, one + "/like", null, null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aPostNamesItsAuthorAndNothingInternal() {
        Person ann = person("feed-ann");
        Person ben = person("feed-ben");
        jdbc.update("UPDATE app_user SET name = split_part(email, '@', 1) WHERE id = ?", ann.id());

        Map<String, Object> made = post(ann, "Hello\nthere");

        assertThat(made).containsEntry("body", "Hello\nthere").containsEntry("own", true)
                .containsEntry("likeCount", 0).containsEntry("replyCount", 0).containsEntry("editedAt", null)
                .containsEntry("workflow", null);
        Map<String, Object> read = items(feed(ben, "newest")).getFirst();
        assertThat(read).containsEntry("id", made.get("id")).containsEntry("own", false);
        assertThat(read.toString()).contains(ann.username())
                .doesNotContain(ann.id().toString(), ann.email().substring(0, ann.email().indexOf('@')));
    }

    @Test
    void anotherMemberCannotEditOrDeleteAPostOrReply() {
        Person ann = person("own-ann");
        Person ben = person("own-ben");
        String post = POSTS + "/" + post(ann, "Mine").get("id");
        String reply = post + "/replies/" + reply(ann, post, "Also mine").getBody().get("id");

        assertThat(call(HttpMethod.PUT, post, ben.token(), Map.of("body", "Stolen")).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, post, ben.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, reply, ben.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, post, ben.token(), null).getBody()).containsEntry("body", "Mine")
                .containsEntry("replyCount", 1);

        ResponseEntity<Map> edited = call(HttpMethod.PUT, post, ann.token(), Map.of("body", "Better"));
        assertThat(edited.getBody()).containsEntry("body", "Better");
        assertThat(edited.getBody().get("editedAt")).isNotNull();
        assertThat(call(HttpMethod.DELETE, reply, ann.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.DELETE, post, ann.token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.GET, post, ann.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aBlockHidesPostsRepliesAndCountsBothWays() {
        Person ann = person("block-ann");
        Person ben = person("block-ben");
        Person cat = person("block-cat");
        String byAnn = POSTS + "/" + post(ann, "From Ann").get("id");
        String byBen = POSTS + "/" + post(ben, "From Ben").get("id");
        String byCat = POSTS + "/" + post(cat, "From Cat").get("id");
        reply(ann, byCat, "Ann was here");
        reply(ben, byCat, "Ben was here");
        call(HttpMethod.PUT, byAnn + "/save", ben.token(), null);

        block(ann, ben);

        assertThat(bodies(feed(ben, "newest"))).containsExactly("From Cat", "From Ben");
        assertThat(bodies(feed(ann, "newest"))).containsExactly("From Cat", "From Ann");
        assertThat(bodies(feed(ben, "popular"))).doesNotContain("From Ann");
        assertThat(bodies(feed(ben, "saved"))).isEmpty();
        for (Person[] pair : new Person[][] {{ben, ann}, {ann, ben}}) {
            String hidden = pair[1] == ann ? byAnn : byBen;
            assertThat(refusal(call(HttpMethod.GET, hidden, pair[0].token(), null)))
                    .isEqualTo(refusal(call(HttpMethod.GET, POSTS + "/" + UUID.randomUUID(), pair[0].token(), null)));
            assertThat(call(HttpMethod.PUT, hidden + "/like", pair[0].token(), null).getStatusCode())
                    .isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(reply(pair[0], hidden, "Hi").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(bodies(call(HttpMethod.GET, byCat + "/replies", pair[0].token(), null))).hasSize(1)
                    .doesNotContain(pair[1] == ann ? "Ann was here" : "Ben was here");
            assertThat(call(HttpMethod.GET, byCat, pair[0].token(), null).getBody()).containsEntry("replyCount", 1);
        }
        assertThat(call(HttpMethod.GET, byCat, cat.token(), null).getBody()).containsEntry("replyCount", 2);
    }

    @Test
    void postsFollowTheProfileChoicesOfTheirAuthor() {
        Person ann = person("privacy-ann");
        Person fan = person("privacy-fan");
        Person stranger = person("privacy-stranger");
        String post = POSTS + "/" + post(ann, "For followers").get("id");
        follows(fan, ann);

        privacy(ann, "profile", "followers");
        assertThat(bodies(feed(fan, "newest"))).containsExactly("For followers");
        assertThat(bodies(feed(stranger, "newest"))).isEmpty();
        assertThat(call(HttpMethod.GET, post, stranger.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        privacy(ann, "profile", "only_me");
        assertThat(bodies(feed(fan, "following"))).isEmpty();
        assertThat(bodies(feed(ann, "newest"))).containsExactly("For followers");

        privacy(ann, "profile", "everyone");
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", ann.id());
        assertThat(bodies(feed(fan, "newest"))).isEmpty();
        assertThat(call(HttpMethod.POST, POSTS, ann.token(), Map.of("body", "Still here?")).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void aMemberWithoutAPageReadsAndSavesButPostsRepliesAndLikesNothing() {
        Person ann = person("page-ann");
        Person reader = privatePerson("page-reader");
        String post = POSTS + "/" + post(ann, "Hello").get("id");

        for (ResponseEntity<Map> refused : List.of(call(HttpMethod.POST, POSTS, reader.token(), Map.of("body", "x")),
                reply(reader, post, "x"), call(HttpMethod.PUT, post + "/like", reader.token(), null))) {
            assertThat(refused.getStatusCode().value()).isEqualTo(422);
            assertThat(refused.getBody()).containsEntry("code", "COMMUNITY_PROFILE_REQUIRED");
        }
        assertThat(call(HttpMethod.PUT, post + "/save", reader.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(items(feed(reader, "saved")).getFirst()).containsEntry("saved", true);
        call(HttpMethod.DELETE, post + "/save", reader.token(), null);
        assertThat(items(feed(reader, "saved"))).isEmpty();
    }

    @Test
    void anAuthorWhoTurnedTheirPageOffStillSeesAndDeletesTheirPostsAndReplies() {
        Person ann = person("off-ann");
        Person ben = person("off-ben");
        String post = POSTS + "/" + post(ann, "Mine").get("id");
        String reply = post + "/replies/" + reply(ann, post, "Also mine").getBody().get("id");
        assertThat(call(HttpMethod.PUT, ME, ann.token(), Map.of("enabled", false, "openToVisitors", false, "bio", ""))
                .getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(bodies(feed(ann, "newest"))).containsExactly("Mine");
        assertThat(call(HttpMethod.GET, post, ann.token(), null).getBody()).containsEntry("own", true)
                .containsEntry("replyCount", 1);
        assertThat(bodies(call(HttpMethod.GET, post + "/replies", ann.token(), null))).containsExactly("Also mine");
        assertThat(bodies(feed(ben, "newest"))).isEmpty();
        assertThat(call(HttpMethod.GET, post, ben.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        assertThat(call(HttpMethod.PUT, post, ann.token(), Map.of("body", "Changed")).getBody())
                .containsEntry("body", "Changed");
        assertThat(call(HttpMethod.DELETE, reply, ann.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.DELETE, post, ann.token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(bodies(feed(ann, "newest"))).isEmpty();
    }

    @Test
    void aPostOrReplyHiddenByModerationIsNotRead() {
        Person ann = person("hidden-ann");
        Person ben = person("hidden-ben");
        String kept = POSTS + "/" + post(ann, "Kept").get("id");
        Object hidden = post(ann, "Hidden").get("id");
        Object hiddenReply = reply(ann, kept, "Hidden reply").getBody().get("id");
        jdbc.update("UPDATE community_post SET status = 'hidden' WHERE id = ?::uuid", hidden);
        jdbc.update("UPDATE community_reply SET status = 'hidden' WHERE id = ?::uuid", hiddenReply);

        for (String sort : List.of("newest", "popular")) {
            assertThat(bodies(feed(ben, sort))).as(sort).containsExactly("Kept");
        }
        assertThat(call(HttpMethod.GET, POSTS + "/" + hidden, ben.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, POSTS + "/" + hidden, ann.token(), Map.of("body", "x")).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(items(call(HttpMethod.GET, kept + "/replies", ben.token(), null))).isEmpty();
        assertThat(call(HttpMethod.GET, kept, ben.token(), null).getBody()).containsEntry("replyCount", 0);
    }

    // ---- input and limits ----

    @Test
    void textOfNothingButUnicodeSpacesIsRefused() {
        Person ann = person("blank-ann");
        String post = POSTS + "/" + post(ann, "Hello").get("id");

        for (String blank : List.of("\u00a0", "\u2003\u202f\u3000", "\u200b\ufeff", "\u007f")) {
            for (ResponseEntity<Map> refused : List.of(
                    call(HttpMethod.POST, POSTS, ann.token(), Map.of("body", blank)),
                    call(HttpMethod.PUT, post, ann.token(), Map.of("body", blank)), reply(ann, post, blank))) {
                assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            }
        }
        assertThat(bodies(feed(ann, "newest"))).containsExactly("Hello");
    }

    @Test
    void inputIsCheckedAndHourlyLimitsHold() {
        Person ann = person("limit-ann");
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("body", " "),
                Map.of("body", "x".repeat(4001)), Map.of("body", "x", "imageUploadIds",
                        List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                                UUID.randomUUID())))) {
            assertThat(call(HttpMethod.POST, POSTS, ann.token(), bad).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (String query : List.of("?sort=hot", "?cursor=nonsense", "?size=51")) {
            assertThat(call(HttpMethod.GET, POSTS + query, ann.token(), null).getStatusCode()).as(query)
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        String post = POSTS + "/" + post(ann, "1").get("id");
        for (int i = 2; i <= 5; i++) {
            post(ann, Integer.toString(i));
        }
        ResponseEntity<Map> sixth = call(HttpMethod.POST, POSTS, ann.token(), Map.of("body", "6"));
        assertThat(sixth.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(sixth.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotNull();

        reply(ann, post, "a");
        reply(ann, post, "b");
        assertThat(reply(ann, post, "c").getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(bodies(call(HttpMethod.GET, post + "/replies", ann.token(), null))).containsExactly("a", "b");
    }

    // ---- orders and paging ----

    @Test
    void everyOrderStaysStableWhilePostsAndLikesArrive() {
        Person ann = person("paging-ann");
        Person reader = person("paging-reader");
        follows(reader, ann);
        List<UUID> seeded = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID id = UUID.randomUUID();
            // Two share a time, so the id decides between them.
            jdbc.update("INSERT INTO community_post (id, author_id, body, created_at)"
                    + " VALUES (?, ?, ?, now() - make_interval(hours => ?))", id, ann.id(), "p" + i, 1 + i / 2);
            seeded.add(id);
        }
        Timestamp earlier = Timestamp.from(Instant.now().minusSeconds(60));
        like(seeded.get(4), 2, earlier);
        like(seeded.get(2), 1, earlier);

        for (String sort : List.of("newest", "following", "popular")) {
            String path = POSTS + "?size=2&sort=" + sort;
            List<String> read = new ArrayList<>();
            ResponseEntity<Map> page = call(HttpMethod.GET, path, reader.token(), null);
            read.addAll(bodies(page));
            Timestamp later = Timestamp.from(Instant.now().plusSeconds(60));
            jdbc.update("INSERT INTO community_post (id, author_id, body, created_at) VALUES (?, ?, 'late', ?)",
                    UUID.randomUUID(), ann.id(), later);
            like(seeded.get(0), 9, later);
            while (page.getBody().get("nextCursor") != null) {
                page = call(HttpMethod.GET, path + "&cursor=" + page.getBody().get("nextCursor"), reader.token(),
                        null);
                read.addAll(bodies(page));
            }

            assertThat(read).as(sort).containsExactlyInAnyOrder("p0", "p1", "p2", "p3", "p4");
            if ("popular".equals(sort)) {
                assertThat(read).startsWith("p4", "p2");
            }
            jdbc.update("DELETE FROM community_post WHERE body = 'late'");
            jdbc.update("DELETE FROM community_post_like WHERE post_id = ?", seeded.get(0));
        }
    }

    @Test
    void theFollowingOrderHoldsOnlyFollowedMembers() {
        Person followed = person("following-yes");
        Person other = person("following-no");
        Person reader = person("following-reader");
        follows(reader, followed);
        post(followed, "Followed");
        post(other, "Other");

        assertThat(bodies(feed(reader, "following"))).containsExactly("Followed");
        assertThat(bodies(feed(reader, "newest"))).containsExactly("Other", "Followed");
    }

    // ---- attachments ----

    @Test
    void anAttachedWorkflowShowsAsUnavailableOnceItIsNotPublished() {
        Person ann = person("attach-ann");
        Person ben = person("attach-ben");
        UUID workflow = newWorkflow(ann.id(), true, new NewWorkflowStep("only", "echo", null)).id();
        UUID draft = newWorkflow(ann.id(), false, new NewWorkflowStep("only", "echo", null)).id();
        String name = jdbc.queryForObject("SELECT name FROM workflow WHERE id = ?", String.class, workflow);
        String post = POSTS + "/" + created(call(HttpMethod.POST, POSTS, ann.token(),
                Map.of("body", "Try it", "workflowId", workflow))).get("id");
        assertThat(call(HttpMethod.POST, POSTS, ann.token(), Map.of("body", "x", "workflowId", draft)).getBody())
                .containsEntry("code", "COMMUNITY_WORKFLOW_UNAVAILABLE");

        assertThat(call(HttpMethod.GET, post, ben.token(), null).getBody().get("workflow"))
                .isEqualTo(Map.of("id", workflow.toString(), "name", name));
        for (String[] change : new String[][] {{"moderation_status = 'hidden'", "moderation_status = 'visible'"},
            {"visibility = 'private', is_shared = false", "visibility = 'public', is_shared = true"},
            {"deleted_at = now()", "deleted_at = NULL"}}) {
            jdbc.update("UPDATE workflow SET " + change[0] + " WHERE id = ?", workflow);
            String read = call(HttpMethod.GET, post, ben.token(), null, String.class).getBody();
            assertThat(read).as(change[0]).contains("\"workflow\":{").doesNotContain(name, workflow.toString());
            jdbc.update("UPDATE workflow SET " + change[1] + " WHERE id = ?", workflow);
        }
    }

    @Test
    void imagesAreKeptInOrderServedByLinkAndBelongToTheirUploader() throws IOException {
        Person ann = person("image-ann");
        Person ben = person("image-ben");
        UUID wide = upload(ann, ImageFixtures.png(80, 20));
        UUID tall = upload(ann, ImageFixtures.png(20, 80));

        ResponseEntity<Map> stolen = call(HttpMethod.POST, POSTS, ben.token(),
                Map.of("body", "Not mine", "imageUploadIds", List.of(wide)));
        assertThat(stolen.getStatusCode().value()).isEqualTo(422);
        assertThat(stolen.getBody()).containsEntry("code", "COMMUNITY_IMAGE_REFUSED");
        Map<String, Object> made = created(call(HttpMethod.POST, POSTS, ann.token(),
                Map.of("body", "Two pictures", "imageUploadIds", List.of(wide, tall))));

        List<Map<String, Object>> images = images(items(feed(ben, "newest")).getFirst());
        assertThat(images).extracting(image -> image.get("width")).containsExactly(80, 20);
        String url = (String) images.getFirst().get("url");
        assertThat(url).doesNotContain(ann.id().toString());
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        assertThat(connection.getResponseCode()).isEqualTo(200);
        assertThat(connection.getContentType()).isEqualTo("image/png");

        assertThat(call(HttpMethod.DELETE, POSTS + "/" + made.get("id"), ann.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_post_image WHERE post_id = ?::uuid", Long.class,
                made.get("id"))).isZero();
    }

    // ---- notifications ----

    @Test
    void likesOfADayAreGroupedRepliesAreNotAndEachHasItsOwnChoice() {
        Person ann = person("notice-ann");
        Person ben = person("Notice Ben");
        Person cat = person("Notice Cat");
        Object id = post(ann, "Hello").get("id");
        String post = POSTS + "/" + id;

        call(HttpMethod.PUT, post + "/like", ann.token(), null);
        call(HttpMethod.PUT, post + "/like", ben.token(), null);
        call(HttpMethod.DELETE, post + "/like", ben.token(), null);
        call(HttpMethod.PUT, post + "/like", ben.token(), null);
        await().atMost(WAIT).untilAsserted(() -> assertThat(titles(ann)).containsExactly("Notice Ben liked your post"));
        call(HttpMethod.PUT, post + "/like", cat.token(), null);
        await().atMost(WAIT).untilAsserted(() -> assertThat(titles(ann))
                .containsExactly("Notice Cat and 1 other liked your post"));
        assertThat(call(HttpMethod.GET, post, cat.token(), null).getBody()).containsEntry("likeCount", 3)
                .containsEntry("liked", true);

        assertThat(call(HttpMethod.PATCH, "/api/v1/notifications/preferences", ann.token(),
                Map.of("postLike", false)).getBody()).containsEntry("postLike", false).containsEntry("postReply", true);
        reply(ben, post, "Nice");
        await().atMost(WAIT).untilAsserted(() -> assertThat(titles(ann)).contains("Notice Ben replied to your post"));
        assertThat(jdbc.queryForObject("SELECT link FROM notification WHERE user_id = ? AND type = 'post_reply'",
                String.class, ann.id())).isEqualTo("/community/posts/" + id);

        String second = POSTS + "/" + post(ann, "Second").get("id");
        call(HttpMethod.PUT, second + "/like", ben.token(), null);
        settled(ann);
        assertThat(titles(ann)).hasSize(2);
    }

    @Test
    void anAuthorIsNotToldTheNameOfAMemberWhosePageIsClosedToThem() {
        Person ann = person("closed-ann");
        Person shy = person("closed-shy");
        privacy(shy, "profile", "followers");
        String post = POSTS + "/" + post(ann, "Hello").get("id");

        assertThat(call(HttpMethod.PUT, post + "/like", shy.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(reply(shy, post, "Quietly").getStatusCode()).isEqualTo(HttpStatus.CREATED);
        settled(ann);

        assertThat(titles(ann)).isEmpty();
        assertThat(items(call(HttpMethod.GET, post + "/replies", ann.token(), null))).isEmpty();
        assertThat(call(HttpMethod.GET, post, ann.token(), null).getBody()).containsEntry("replyCount", 0);
    }

    @Test
    void removingTheAccountRemovesItsPostsRepliesAndLikes() {
        Person gone = person("erase-gone");
        Person stays = person("erase-stays");
        String kept = POSTS + "/" + post(stays, "Stays").get("id");
        post(gone, "Goes");
        reply(gone, kept, "Goes too");
        call(HttpMethod.PUT, kept + "/like", gone.token(), null);
        call(HttpMethod.PUT, kept + "/save", gone.token(), null);

        jdbc.update("DELETE FROM app_user WHERE id = ?", gone.id());

        for (String rows : List.of("community_post WHERE author_id", "community_reply WHERE author_id",
                "community_post_like WHERE user_id", "community_post_save WHERE user_id",
                "community_like_notice WHERE liker_id")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + rows + " = ?", Long.class, gone.id())).as(rows)
                    .isZero();
        }
        assertThat(call(HttpMethod.GET, kept, stays.token(), null).getBody()).containsEntry("likeCount", 0)
                .containsEntry("replyCount", 0);
    }

    // ---- calls ----

    private Map<String, Object> post(Person author, String body) {
        return created(call(HttpMethod.POST, POSTS, author.token(), Map.of("body", body)));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> created(ResponseEntity<Map> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private ResponseEntity<Map> reply(Person author, String post, String body) {
        return call(HttpMethod.POST, post + "/replies", author.token(), Map.of("body", body));
    }

    private ResponseEntity<Map> feed(Person reader, String sort) {
        return call(HttpMethod.GET, POSTS + "?sort=" + sort, reader.token(), null);
    }

    /** Likes by members made only for this. */
    private void like(UUID post, int times, Timestamp createdAt) {
        for (int i = 0; i < times; i++) {
            jdbc.update("INSERT INTO community_post_like (post_id, user_id, created_at) VALUES (?, ?, ?)", post,
                    newUser("liker").id(), createdAt);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(ResponseEntity<Map> page) {
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) page.getBody().get("items");
    }

    private static List<String> bodies(ResponseEntity<Map> page) {
        return items(page).stream().map(item -> (String) item.get("body")).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> images(Map<String, Object> post) {
        return (List<Map<String, Object>>) post.get("images");
    }

    /** Waits until every event naming the member was delivered or suppressed. */
    private void settled(Person member) {
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication"
                + " WHERE completion_date IS NULL AND serialized_event LIKE ?", Long.class, "%" + member.id() + "%"))
                .isZero());
    }

    private List<String> titles(Person member) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "en");
        Map<?, ?> body = restTemplate.exchange("/api/v1/notifications", HttpMethod.GET, new HttpEntity<>(headers),
                Map.class).getBody();
        return ((List<?>) body.get("items")).stream().map(Map.class::cast)
                .filter(item -> List.of("post_like", "post_reply").contains(item.get("type")))
                .map(item -> (String) item.get("title")).toList();
    }

    private UUID upload(Person owner, byte[] png) throws IOException {
        Map<String, Object> grant = created(call(HttpMethod.POST, "/api/v1/profile/images/uploads", owner.token(),
                Map.of("fileName", "photo.png", "size", png.length)));
        HttpURLConnection connection =
                (HttpURLConnection) URI.create((String) grant.get("url")).toURL().openConnection();
        connection.setRequestMethod("PUT");
        connection.setDoOutput(true);
        ((Map<?, ?>) grant.get("headers")).forEach((name, value) ->
                connection.setRequestProperty((String) name, (String) value));
        connection.setFixedLengthStreamingMode(png.length);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(png);
        }
        assertThat(connection.getResponseCode()).isEqualTo(200);
        return UUID.fromString((String) grant.get("uploadId"));
    }
}
