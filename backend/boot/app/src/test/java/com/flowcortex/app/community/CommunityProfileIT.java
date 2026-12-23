package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.media.ImageFixtures;
import com.flowcortex.workflow.api.NewWorkflowStep;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/** Who may open a member's page and what it says, over real HTTP. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.community.enabled=true", "flowcortex.community.follows-per-hour=3"})
@AutoConfigureTestRestTemplate
class CommunityProfileIT extends AbstractCommunityIT {

    @Test
    void aStrangerGetsTheSame404ForEveryMemberWhoIsNotShown() {
        Person stranger = person("same-stranger");
        Person off = privatePerson("same-private");
        Person onlyMe = person("same-only-me");
        privacy(onlyMe, "profile", "only_me");
        Person followersOnly = person("same-followers");
        privacy(followersOnly, "profile", "followers");
        Person suspended = person("same-suspended");
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", suspended.id());
        Person leaving = person("same-leaving");
        jdbc.update("UPDATE app_user SET deletion_requested_at = now(), deletion_scheduled_at = now() + interval '7 days'"
                + " WHERE id = ?", leaving.id());
        Person blocker = person("same-blocker");
        assertThat(block(blocker, stranger).getStatusCode()).isEqualTo(HttpStatus.OK);
        Person blocked = person("same-blocked");
        assertThat(block(stranger, blocked).getStatusCode()).isEqualTo(HttpStatus.OK);

        Map<String, Object> unknown = refusal(page(stranger, "nobody_has_this"));

        assertThat(unknown).containsEntry("status code", 404);
        for (Person hidden : List.of(off, onlyMe, followersOnly, suspended, leaving, blocker, blocked)) {
            assertThat(refusal(page(stranger, hidden))).isEqualTo(unknown);
            assertThat(refusal(follow(stranger, hidden))).isEqualTo(unknown);
            assertThat(refusal(block(stranger, hidden))).isEqualTo(unknown);
            for (String part : List.of("avatar", "workflows", "followers", "following")) {
                assertThat(refusal(list(stranger, hidden, part))).as(part).isEqualTo(unknown);
            }
        }
    }

    @Test
    void aMemberReadsThePageAndNothingInternal() {
        Person reader = person("page-reader");
        Person member = person("page-member");
        UUID published = newWorkflow(member.id(), true, new NewWorkflowStep("only", "echo", null)).id();
        UUID kept = newWorkflow(member.id(), false, new NewWorkflowStep("only", "echo", null)).id();
        UUID moderated = newWorkflow(member.id(), true, new NewWorkflowStep("only", "echo", null)).id();
        jdbc.update("UPDATE workflow SET moderation_status = 'hidden' WHERE id = ?", moderated);

        ResponseEntity<String> page = call(HttpMethod.GET, MEMBERS + member.username(), reader.token(), null,
                String.class);
        ResponseEntity<String> workflows = call(HttpMethod.GET, MEMBERS + member.username() + "/workflows",
                reader.token(), null, String.class);

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("\"name\":\"page-member\"").contains("\"bio\":\"Hello\"")
                .contains("\"joinedMonth\":\"" + YearMonth.now(ZoneId.of("Asia/Ho_Chi_Minh")) + "\"")
                .contains("\"workflowCount\":1").contains("\"followerCount\":0").contains("\"self\":false");
        assertThat(workflows.getBody()).contains(published.toString()).doesNotContain(kept.toString())
                .doesNotContain(moderated.toString());
        assertThat(page.getBody() + workflows.getBody()).doesNotContain(member.id().toString())
                .doesNotContain(member.email()).doesNotContainIgnoringCase("email").doesNotContainIgnoringCase("phone");
    }

    @Test
    void aVisitorReadsOnlyWhatTheOwnerOpened() {
        Person member = person("visitor-member");
        Person fan = person("visitor-fan");
        follows(fan, member);

        assertThat(page(null, member).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        publish(member, true);
        assertThat(page(null, member).getStatusCode()).isEqualTo(HttpStatus.OK);
        privacy(member, "activity", "everyone");
        assertThat(usernames(list(null, member, "followers"))).as("the fan is not open to visitors").isEmpty();
        assertThat(page(null, member).getBody()).containsEntry("followerCount", 0);

        privacy(member, "profile", "followers");
        assertThat(page(null, member).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, MEMBERS + member.username(), "not-a-token", null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        for (ResponseEntity<Map> refused : List.of(call(HttpMethod.GET, ME, null, null),
                call(HttpMethod.PUT, MEMBERS + member.username() + "/follow", null, null),
                call(HttpMethod.POST, MEMBERS + member.username() + "/block", null, null))) {
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void theFourPrivacySettingsDecideWhatAFollowerAndAStrangerSee() {
        Person member = person("privacy-member");
        Person follower = person("privacy-follower");
        Person stranger = person("privacy-stranger");
        follows(follower, member);

        assertThat(page(stranger, member).getBody()).containsEntry("listsOpen", false)
                .containsEntry("followerCount", 1);
        assertThat(list(stranger, member, "followers").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(usernames(list(follower, member, "followers"))).containsExactly(follower.username());

        privacy(member, "activity", "everyone");
        assertThat(usernames(list(stranger, member, "followers"))).containsExactly(follower.username());

        privacy(member, "stats", "hide");
        assertThat(page(stranger, member).getBody()).containsEntry("followerCount", null)
                .containsEntry("workflowCount", null).containsEntry("listsOpen", false);
        assertThat(page(member, member).getBody()).containsEntry("followerCount", 1).containsEntry("listsOpen", true);

        privacy(member, "profile", "followers");
        privacy(member, "message", "only_me");
        assertThat(page(stranger, member).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(page(follower, member).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aFollowOpensNothingWhileTheFollowersOwnPageIsOff() {
        Person member = person("dormant-member");
        Person follower = person("dormant-follower");
        follows(follower, member);
        privacy(member, "profile", "followers");

        call(HttpMethod.PUT, ME, follower.token(), Map.of("enabled", false, "openToVisitors", false, "bio", ""));

        assertThat(page(follower, member).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(usernames(list(member, member, "followers"))).isEmpty();
        assertThat(page(member, member).getBody()).containsEntry("followerCount", 0);
    }

    @Test
    void theViewUsesTheSameDefaultsAsThePreferencesRoute() {
        Person member = person("defaults-member");
        ResponseEntity<Map> preferences = call(HttpMethod.GET, "/api/v1/auth/profile/preferences", member.token(),
                null);

        Map<String, Object> view = jdbc.queryForMap("SELECT profile_privacy, activity_privacy, stats_privacy"
                + " FROM community_member WHERE user_id = ?", member.id());

        assertThat((Map<?, ?>) preferences.getBody().get("privacy")).isEqualTo(Map.of("profile",
                view.get("profile_privacy"), "activity", view.get("activity_privacy"), "stats",
                view.get("stats_privacy"), "message", "everyone"));
    }

    @Test
    void thePageNeedsAUsernameAndABoundedPlainBio() {
        Person member = privatePerson("settings-member");
        jdbc.update("UPDATE app_user SET username = NULL WHERE id = ?", member.id());

        ResponseEntity<Map> noName = call(HttpMethod.PUT, ME, member.token(),
                Map.of("enabled", true, "openToVisitors", false, "bio", ""));
        ResponseEntity<Map> longBio = call(HttpMethod.PUT, ME, member.token(),
                Map.of("enabled", false, "openToVisitors", false, "bio", "x".repeat(301)));
        ResponseEntity<Map> saved = call(HttpMethod.PUT, ME, member.token(),
                Map.of("enabled", false, "openToVisitors", true, "bio", " line one\nline\u0000 two "));

        assertThat(noName.getStatusCode().value()).isEqualTo(422);
        assertThat(noName.getBody()).containsEntry("code", "COMMUNITY_USERNAME_REQUIRED");
        assertThat(longBio.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(saved.getBody()).containsEntry("bio", "line one\nline two").containsEntry("enabled", false);
    }

    @Test
    void theAvatarIsServedAsBytesToWhoeverMayOpenThePage() throws Exception {
        Person member = person("avatar-member");
        Person reader = person("avatar-reader");
        byte[] png = ImageFixtures.png(8, 8);
        String key = "profile/" + member.id() + "/avatar/" + UUID.randomUUID();
        try (S3Client store = objectStore()) {
            store.putObject(o -> o.bucket(MEDIA_BUCKET).key(key).contentType("image/png"), RequestBody.fromBytes(png));
        }
        jdbc.update("INSERT INTO profile_image (id, user_id, slot, role, object_key, mime_type, width, height, bytes,"
                + " created_at) VALUES (?, ?, 'avatar', 'current', ?, 'image/png', 8, 8, ?, now())",
                UUID.randomUUID(), member.id(), key, png.length);

        ResponseEntity<byte[]> avatar = call(HttpMethod.GET, MEMBERS + member.username() + "/avatar", reader.token(),
                null, byte[].class);

        assertThat(page(reader, member).getBody()).containsEntry("hasAvatar", true);
        assertThat(avatar.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(avatar.getBody()).isEqualTo(png);
        assertThat(list(null, member, "avatar").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
