package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.user.api.UserView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Reports of posts and replies from the member's button to the staff queue. The database is shared: each test starts
 * from an empty feed, which empties the queue with it.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "flowcortex.community.enabled=true")
@AutoConfigureTestRestTemplate
class CommunityReportsIT extends AbstractCommunityIT {

    private static final String POSTS = "/api/v1/community/posts";
    private static final String QUEUE = "/api/v1/admin/community-reports";
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final Map<String, Object> SPAM = Map.of("reason", "spam");

    private UserView manager;
    private String managerToken;

    @BeforeEach
    void emptyFeedAndAManager() {
        jdbc.update("DELETE FROM community_post");
        manager = staff("OPERATION_MANAGER");
        managerToken = loginAs(manager);
    }

    // ---- reporting ----

    @Test
    void ownUnseenAndUnknownContentIsRefusedAndNothingIsStored() {
        Person ann = person("report-ann");
        Person ben = person("report-ben");
        String post = POSTS + "/" + seedPost(ann, "Hello");
        String reply = post + "/replies/" + seedReply(ann, post, "Mine too");

        assertThat(report(ann, post, SPAM).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(report(ann, reply, SPAM).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, post + "/report", null, SPAM).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of(), Map.of("reason", "copyright"),
                Map.of("reason", "spam", "details", "x".repeat(1001)))) {
            assertThat(report(ben, post, bad).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        String otherPost = POSTS + "/" + seedPost(ann, "Another");
        assertThat(report(ben, otherPost + reply.substring(post.length()), SPAM).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        block(ann, ben);
        assertThat(refusal(report(ben, post, SPAM)))
                .isEqualTo(refusal(report(ben, POSTS + "/" + UUID.randomUUID(), SPAM)));
        assertThat(report(ben, post, SPAM).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(report(ben, reply, SPAM).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_report", Long.class)).isZero();
    }

    @Test
    void aRepeatedReportIsStoredOnceAndTheEleventhOfAnHourIsRefused() {
        Person ann = person("bound-ann");
        Person ben = person("bound-ben");
        List<String> seeded = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            seeded.add(POSTS + "/" + seedPost(ann, "p" + i));
        }

        for (int i = 0; i < 3; i++) {
            assertThat(report(ben, seeded.getFirst(), Map.of("reason", "spam", "details", "n" + i)).getStatusCode())
                    .isEqualTo(HttpStatus.NO_CONTENT);
        }
        assertThat(jdbc.queryForList("SELECT details FROM community_report", String.class)).containsExactly("n0");
        for (int i = 1; i < 10; i++) {
            assertThat(report(ben, seeded.get(i), SPAM).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        }

        ResponseEntity<Map> eleventh = report(ben, seeded.get(10), SPAM);
        assertThat(eleventh.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(eleventh.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotNull();
        assertThat(report(ben, seeded.getFirst(), SPAM).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    // ---- the queue ----

    @Test
    void theQueueHoldsOneRowPerContentWithCountsImagesAndNoReporter() {
        Person ann = person("queue-ann");
        Person ben = person("queue-ben");
        Person cat = person("queue-cat");
        UUID post = seedPost(ann, "Buy now");
        jdbc.update("INSERT INTO community_post_image (id, post_id, position, object_key, mime_type, width, height)"
                + " VALUES (?, ?, 0, 'profile/community/reported', 'image/png', 40, 30)", UUID.randomUUID(), post);
        UUID reply = seedReply(ann, POSTS + "/" + post, "And here");
        String path = POSTS + "/" + post;
        report(ben, path, Map.of("reason", "scam", "details", "Asks for money"));
        report(cat, path, Map.of("reason", "scam"));
        report(ben, path + "/replies/" + reply, SPAM);

        ResponseEntity<Map> page = queue("");

        assertThat(page.getBody()).containsEntry("total", 2);
        List<Map<String, Object>> rows = items(page);
        assertThat(rows).extracting(row -> row.get("id")).containsExactly(reply.toString(), post.toString());
        assertThat(rows.getFirst()).containsEntry("kind", "reply").containsEntry("body", "And here")
                .containsEntry("images", List.of()).containsEntry("notes", List.of());
        Map<String, Object> row = rows.getLast();
        assertThat(row).containsEntry("kind", "post").containsEntry("body", "Buy now").containsEntry("hidden", false)
                .containsEntry("openReports", 2).containsEntry("authorUsername", ann.username())
                .containsEntry("reasons", List.of(Map.of("reason", "scam", "count", 2)))
                .containsEntry("notes", List.of("Asks for money"));
        assertThat((List<?>) row.get("images")).hasSize(1);
        assertThat(page.getBody().toString()).doesNotContain(ben.username(), ben.id().toString(), cat.username(),
                cat.id().toString(), ann.email());

        assertThat(items(queue("?size=1&page=1"))).extracting(item -> item.get("id")).containsExactly(post.toString());
        assertThat(items(queue("?status=handled"))).isEmpty();
        assertThat(queue("?status=all").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(queue("?size=101").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aHiddenPostLeavesEveryReadUntilItIsRestored() {
        Person ann = person("hide-ann");
        Person ben = person("hide-ben");
        follows(ben, ann);
        UUID post = seedPost(ann, "Hide me");
        String path = POSTS + "/" + post;
        call(HttpMethod.PUT, path + "/save", ben.token(), null);
        report(ben, path, Map.of("reason", "harmful", "details", "Secret note"));

        assertThat(act("post", post, "hide", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(act("post", post, "hide", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);

        for (String sort : List.of("newest", "following", "popular", "saved")) {
            assertThat(items(call(HttpMethod.GET, POSTS + "?sort=" + sort, ben.token(), null))).as(sort).isEmpty();
        }
        assertThat(call(HttpMethod.GET, path, ben.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, path + "/replies", ben.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, path + "/like", ben.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(report(ben, path, SPAM).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(items(queue(""))).isEmpty();
        assertThat(items(queue("?status=handled")).getFirst()).containsEntry("hidden", true)
                .containsEntry("openReports", 0).containsEntry("notes", List.of("Secret note"));
        assertThat(jdbc.queryForMap("SELECT status, closed_by FROM community_report"))
                .containsEntry("status", "hidden").containsEntry("closed_by", manager.id());

        await().atMost(WAIT).untilAsserted(() -> assertThat(notices(ann)).hasSize(1));
        assertThat(notices(ann).getFirst()).containsEntry("title_code", "notification.communityHidden.post.title");
        assertThat(notices(ann).toString()).doesNotContain("Secret note", "harmful", ben.username(),
                ben.id().toString(), "hide-ben");
        assertThat(notices(ben)).isEmpty();

        assertThat(act("post", post, "restore", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(act("post", post, "restore", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.GET, path, ben.token(), null).getBody()).containsEntry("body", "Hide me");
        assertThat(items(queue("?status=handled")).getFirst()).containsEntry("hidden", false);
    }

    @Test
    void aHiddenReplyLeavesTheListAndTheCount() {
        Person ann = person("hide-reply-ann");
        Person ben = person("hide-reply-ben");
        UUID post = seedPost(ann, "Kept");
        String path = POSTS + "/" + post;
        UUID reply = seedReply(ben, path, "Hide me");
        report(ann, path + "/replies/" + reply, SPAM);

        assertThat(act("reply", reply, "hide", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(items(call(HttpMethod.GET, path + "/replies", ann.token(), null))).isEmpty();
        assertThat(call(HttpMethod.GET, path, ann.token(), null).getBody()).containsEntry("replyCount", 0);
        await().atMost(WAIT).untilAsserted(() -> assertThat(notices(ben)).hasSize(1));
        assertThat(notices(ben).getFirst()).containsEntry("title_code", "notification.communityHidden.reply.title")
                .containsEntry("link", path.substring("/api/v1".length()));

        act("reply", reply, "restore", managerToken);
        assertThat(items(call(HttpMethod.GET, path + "/replies", ann.token(), null))).hasSize(1);
    }

    @Test
    void aDismissalLeavesTheContentAndANewReportOpensTheRowAgain() {
        Person ann = person("dismiss-ann");
        Person ben = person("dismiss-ben");
        Person cat = person("dismiss-cat");
        UUID post = seedPost(ann, "Fine");
        String path = POSTS + "/" + post;
        report(ben, path, Map.of("reason", "other", "details", "I do not like it"));

        assertThat(act("post", post, "dismiss", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(act("post", post, "dismiss", managerToken)).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(call(HttpMethod.GET, path, ben.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(items(queue(""))).isEmpty();
        assertThat(items(queue("?status=handled"))).hasSize(1);
        report(ben, path, SPAM);
        assertThat(items(queue(""))).isEmpty();

        report(cat, path, SPAM);
        assertThat(items(queue("")).getFirst()).containsEntry("openReports", 1)
                .containsEntry("reasons", List.of(Map.of("reason", "spam", "count", 1)))
                .containsEntry("notes", List.of());
        assertThat(items(queue("?status=handled"))).isEmpty();
    }

    // ---- staff access and audit ----

    @Test
    void eachMissingPermissionIs403() {
        Person ann = person("access-ann");
        Person ben = person("access-ben");
        UUID post = seedPost(ann, "Hello");
        report(ben, POSTS + "/" + post, SPAM);
        String member = loginAs(staff("MEMBER"));
        String viewer = loginAs(staff("CUSTOMER_SUPPORT"));
        String hider = loginAs(staff("PLATFORM_OPERATOR"));

        assertThat(call(HttpMethod.GET, QUEUE, null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.GET, QUEUE, member, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, QUEUE, hider, null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, QUEUE, viewer, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        for (String token : List.of(member, viewer, hider)) {
            for (String action : List.of("hide", "restore", "dismiss")) {
                assertThat(act("post", post, action, token)).as(action).isEqualTo(HttpStatus.FORBIDDEN);
            }
        }

        jdbc.update("INSERT INTO role_permission (role_code, permission_key) VALUES ('CUSTOMER_SUPPORT', "
                + "'moderation.report.resolve') ON CONFLICT DO NOTHING");
        try {
            assertThat(act("post", post, "hide", viewer)).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(act("post", post, "restore", viewer)).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(act("post", post, "dismiss", viewer)).isEqualTo(HttpStatus.NO_CONTENT);
        } finally {
            jdbc.update("DELETE FROM role_permission WHERE role_code = 'CUSTOMER_SUPPORT' "
                    + "AND permission_key = 'moderation.report.resolve'");
        }
        assertThat(jdbc.queryForObject("SELECT status FROM community_post WHERE id = ?", String.class, post))
                .isEqualTo("visible");
    }

    @Test
    void eachActionIsAuditedByContentIdWithoutTextOrNote() {
        Person ann = person("audit-ann");
        Person ben = person("audit-ben");
        UUID post = seedPost(ann, "Audited words");
        report(ben, POSTS + "/" + post, Map.of("reason", "other", "details", "Audited note"));

        for (String action : List.of("dismiss", "hide", "restore")) {
            act("post", post, action, managerToken);

            List<Map<String, Object>> rows = jdbc.queryForList("SELECT resource_id, status, to_jsonb(e)::text AS entry"
                    + " FROM admin_audit_event e WHERE actor_user_id = ? AND action = ?", manager.id(),
                    "community_report." + action);
            assertThat(rows).as(action).hasSize(1);
            assertThat(rows.getFirst()).containsEntry("resource_id", post.toString()).containsEntry("status", "success");
            assertThat(rows.getFirst().get("entry").toString()).doesNotContain("Audited words", "Audited note");
        }
    }

    @Test
    void contentWithoutAReportIsNotFoundForStaff() {
        UUID post = seedPost(person("none-ann"), "Hello");

        for (String action : List.of("hide", "restore", "dismiss")) {
            assertThat(act("post", post, action, managerToken)).as(action).isEqualTo(HttpStatus.NOT_FOUND);
        }
        assertThat(act("member", post, "hide", managerToken)).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryForObject("SELECT status FROM community_post WHERE id = ?", String.class, post))
                .isEqualTo("visible");
    }

    @Test
    void reportsGoWithTheReporterAndWithTheContent() {
        Person ann = person("gone-ann");
        Person ben = person("gone-ben");
        Person cat = person("gone-cat");
        UUID first = seedPost(ann, "First");
        UUID second = seedPost(ann, "Second");
        report(ben, POSTS + "/" + first, SPAM);
        report(cat, POSTS + "/" + second, SPAM);

        jdbc.update("DELETE FROM app_user WHERE id = ?", ben.id());
        assertThat(items(queue(""))).extracting(row -> row.get("id")).containsExactly(second.toString());
        assertThat(call(HttpMethod.DELETE, POSTS + "/" + second, ann.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_report", Long.class)).isZero();
    }

    // ---- calls ----

    private UserView staff(String role) {
        return userService.createUser(newUser("report-admin").id(), uniqueEmail("report-staff"), "password123",
                "Staff " + role, role);
    }

    /** Written straight to the table, so the hourly limit of posts does not count. */
    private UUID seedPost(Person author, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO community_post (id, author_id, body, created_at) VALUES (?, ?, ?, now())", id,
                author.id(), body);
        return id;
    }

    private UUID seedReply(Person author, String post, String body) {
        ResponseEntity<Map> made = call(HttpMethod.POST, post + "/replies", author.token(), Map.of("body", body));
        assertThat(made.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return UUID.fromString((String) made.getBody().get("id"));
    }

    private ResponseEntity<Map> report(Person reporter, String content, Map<String, Object> body) {
        return call(HttpMethod.POST, content + "/report", reporter.token(), body);
    }

    private ResponseEntity<Map> queue(String query) {
        return call(HttpMethod.GET, QUEUE + query, managerToken, null);
    }

    private HttpStatus act(String kind, UUID id, String action, String token) {
        return HttpStatus.valueOf(call(HttpMethod.POST, QUEUE + "/" + kind + "/" + id + "/" + action, token, null)
                .getStatusCode().value());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(ResponseEntity<Map> page) {
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (List<Map<String, Object>>) page.getBody().get("items");
    }

    private List<Map<String, Object>> notices(Person member) {
        return jdbc.queryForList("SELECT * FROM notification WHERE user_id = ? AND type = 'community_hidden'",
                member.id());
    }
}
