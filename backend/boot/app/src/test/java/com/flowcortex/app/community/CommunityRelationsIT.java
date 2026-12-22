package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Follow, block, their limits and the notification, over real HTTP. At most three follows an hour here. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.community.enabled=true", "flowcortex.community.follows-per-hour=3"})
@AutoConfigureTestRestTemplate
class CommunityRelationsIT extends AbstractCommunityIT {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @Test
    void aBlockEndsFollowsBothWaysAndHidesBothWaysWithoutAWord() {
        Person ann = person("block-ann");
        Person ben = person("block-ben");
        Person third = person("block-third");
        privacy(third, "activity", "everyone");
        follows(ann, ben);
        follows(ben, ann);
        follows(ann, third);
        follows(ben, third);

        ResponseEntity<Map> made = block(ann, ben);

        assertThat(made.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(made.getBody()).containsEntry("username", ben.username())
                .doesNotContainValue(ben.id().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM community_follow WHERE follower_id IN (?, ?)"
                + " AND member_id IN (?, ?)", Long.class, ann.id(), ben.id(), ann.id(), ben.id())).isZero();
        assertThat(page(ann, ben).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(page(ben, ann).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(follow(ben, ann).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(usernames(list(ben, third, "followers"))).containsExactly(ben.username());
        assertThat(page(ben, third).getBody()).containsEntry("followerCount", 1);
        assertThat(usernames(list(ann, third, "followers"))).containsExactly(ann.username());
        assertThat(usernames(call(HttpMethod.GET, ME + "/blocks", ben.token(), null))).isEmpty();
        assertThat(jdbc.queryForList("SELECT DISTINCT type FROM notification WHERE user_id = ?", String.class,
                ben.id())).doesNotContain("blocked");
    }

    @Test
    void onlyTheBlockerCanLiftTheBlockAndNoFollowComesBack() {
        Person ann = person("lift-ann");
        Person ben = person("lift-ben");
        follows(ben, ann);
        Object blockId = block(ann, ben).getBody().get("id");

        assertThat(call(HttpMethod.DELETE, ME + "/blocks/" + blockId, ben.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(usernames(call(HttpMethod.GET, ME + "/blocks", ann.token(), null))).containsExactly(ben.username());
        assertThat(call(HttpMethod.DELETE, ME + "/blocks/" + blockId, ann.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(page(ben, ann).getBody()).containsEntry("following", false).containsEntry("followerCount", 0);
    }

    @Test
    void aFollowerWhosePageIsClosedToTheMemberCanStillBeBlocked() {
        Person ann = person("closed-ann");
        Person ben = person("closed-ben");
        follows(ben, ann);
        privacy(ben, "profile", "followers");

        assertThat(page(ann, ben).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<Map> own = list(ann, ann, "followers");
        assertThat(usernames(own)).containsExactly(ben.username());
        assertThat(((List<?>) own.getBody().get("items")).getFirst().toString()).contains("open=false");
        assertThat(block(ann, ben).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(usernames(list(ann, ann, "followers"))).isEmpty();
    }

    @Test
    void aFollowRacingABlockNeverOutlivesIt() {
        for (int round = 0; round < 6; round++) {
            Person ann = person("race-ann");
            Person ben = person("race-ben");

            CompletableFuture<ResponseEntity<Map>> followed = CompletableFuture.supplyAsync(() -> follow(ben, ann));
            CompletableFuture<ResponseEntity<Map>> blocked = CompletableFuture.supplyAsync(() -> block(ann, ben));

            assertThat(blocked.join().getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(followed.join().getStatusCode()).isIn(HttpStatus.NO_CONTENT, HttpStatus.NOT_FOUND);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM community_follow WHERE follower_id = ?", Long.class,
                    ben.id())).isZero();
        }
    }

    @Test
    void followingIsLimitedPerHourNeedsAPageAndCannotNameOneself() {
        Person fan = person("limit-fan");
        Person first = person("limit-first");
        follows(fan, first);
        follows(fan, first);
        follows(fan, person("limit-second"));
        follows(fan, person("limit-third"));

        ResponseEntity<Map> refused = follow(fan, person("limit-fourth"));

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(refused.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotNull();
        assertThat(follow(fan, first).getStatusCode()).as("a repeat spends nothing").isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<Map> self = follow(first, first);
        assertThat(self.getStatusCode().value()).isEqualTo(422);
        assertThat(self.getBody()).containsEntry("code", "COMMUNITY_SELF");
        assertThat(block(first, first).getBody()).containsEntry("code", "COMMUNITY_SELF");
        assertThat(follow(privatePerson("limit-private"), first).getBody())
                .containsEntry("code", "COMMUNITY_PROFILE_REQUIRED");
    }

    @Test
    void unfollowAnswersTheSameForAnyName() {
        Person fan = person("unfollow-fan");
        Person member = person("unfollow-member");
        follows(fan, member);

        for (String name : List.of(member.username(), "nobody_has_this")) {
            assertThat(call(HttpMethod.DELETE, MEMBERS + name + "/follow", fan.token(), null).getStatusCode())
                    .isEqualTo(HttpStatus.NO_CONTENT);
        }

        assertThat(page(fan, member).getBody()).containsEntry("following", false).containsEntry("followerCount", 0);
    }

    @Test
    void unfollowRemovesTheFollowOfAMemberWhoIsNoLongerShown() {
        Person fan = person("unfollow-gone-fan");
        Map<String, Person> gone = Map.of("page off", person("unfollow-off"), "suspended",
                person("unfollow-suspended"), "leaving", person("unfollow-leaving"));
        gone.values().forEach(member -> follows(fan, member));
        jdbc.update("UPDATE community_profile SET enabled = false WHERE user_id = ?", gone.get("page off").id());
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE id = ?", gone.get("suspended").id());
        jdbc.update("UPDATE app_user SET deletion_requested_at = now(), deletion_scheduled_at = now() + interval '30 days'"
                + " WHERE id = ?", gone.get("leaving").id());

        gone.forEach((state, member) -> {
            assertThat(call(HttpMethod.DELETE, MEMBERS + member.username() + "/follow", fan.token(), null)
                    .getStatusCode()).as(state).isEqualTo(HttpStatus.NO_CONTENT);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM community_follow WHERE follower_id = ?"
                    + " AND member_id = ?", Long.class, fan.id(), member.id())).as(state).isZero();
        });
    }

    @Test
    void aNameTakenFromTheEmailIsNeverShown() {
        Person member = person("email-member");
        Person unnamed = person("email-unnamed");
        Person address = person("email-address");
        jdbc.update("UPDATE app_user SET name = split_part(email, '@', 1) WHERE id = ?", unnamed.id());
        jdbc.update("UPDATE app_user SET name = email WHERE id = ?", address.id());
        follows(unnamed, member);
        follows(address, member);

        for (Person hidden : List.of(unnamed, address)) {
            assertThat(page(member, hidden).getBody()).containsEntry("name", hidden.username());
        }
        assertThat(list(member, member, "followers").getBody().toString()).contains(unnamed.username())
                .doesNotContain(localPart(unnamed), localPart(address));
        await().atMost(WAIT).untilAsserted(() -> assertThat(followTitles(member))
                .containsExactly(address.username() + " and 1 other followed you"));
        assertThat(block(member, unnamed).getBody()).containsEntry("name", unnamed.username());
    }

    private static String localPart(Person person) {
        return person.email().substring(0, person.email().indexOf('@'));
    }

    @Test
    void pagesStayStableWhileFollowsArrive() {
        Person member = person("paging-member");
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Person follower = person("paging-" + i);
            jdbc.update("INSERT INTO community_follow (id, follower_id, member_id, created_at)"
                    + " VALUES (?, ?, ?, '2026-12-01T00:00:00Z')", UUID.randomUUID(), follower.id(), member.id());
            expected.add(follower.username());
        }
        String path = MEMBERS + member.username() + "/followers?size=2";

        List<String> read = new ArrayList<>();
        ResponseEntity<Map> page = call(HttpMethod.GET, path, member.token(), null);
        read.addAll(usernames(page));
        follows(person("paging-late"), member);
        while (page.getBody().get("nextCursor") != null) {
            page = call(HttpMethod.GET, path + "&cursor=" + page.getBody().get("nextCursor"), member.token(), null);
            read.addAll(usernames(page));
        }

        assertThat(read).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(call(HttpMethod.GET, path + "&cursor=nonsense", member.token(), null).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, MEMBERS + member.username() + "/followers?size=51", member.token(), null)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void followersOfOneDayShareANotificationAndEachIsNamedOnce() {
        Person member = person("notice-member");
        Person ann = person("Notice Ann");
        Person ben = person("Notice Ben");
        follows(ann, member);
        await().atMost(WAIT).untilAsserted(() -> assertThat(followTitles(member))
                .containsExactly("Notice Ann followed you"));

        call(HttpMethod.POST, "/api/v1/notifications/read-all", member.token(), null);
        call(HttpMethod.DELETE, MEMBERS + member.username() + "/follow", ann.token(), null);
        follows(ann, member);
        follows(ben, member);

        await().atMost(WAIT).untilAsserted(() -> assertThat(followTitles(member))
                .containsExactly("Notice Ben and 1 other followed you"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND type = 'new_follower'"
                + " AND read_at IS NULL AND link = ?", Long.class, member.id(),
                "/u/" + member.username() + "?list=followers")).isEqualTo(1);
    }

    @Test
    void theNewFollowerChoiceSilencesOnlyThisNotification() {
        Person quiet = person("choice-quiet");
        Person loud = person("choice-loud");
        Person fan = person("choice-fan");
        ResponseEntity<Map> choice = call(HttpMethod.PATCH, "/api/v1/notifications/preferences", quiet.token(),
                Map.of("newFollower", false));
        assertThat(choice.getBody()).containsEntry("newFollower", false).containsEntry("inApp", true);

        follows(fan, quiet);
        follows(fan, loud);

        await().atMost(WAIT).untilAsserted(() -> assertThat(followTitles(loud)).hasSize(1));
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication"
                + " WHERE completion_date IS NULL AND serialized_event LIKE ?", Long.class, "%" + quiet.id() + "%"))
                .isZero());
        assertThat(followTitles(quiet)).isEmpty();
    }

    @Test
    void removingTheAccountRemovesItsCommunityData() {
        Person gone = person("erase-gone");
        Person stays = person("erase-stays");
        Person blocked = person("erase-blocked");
        follows(gone, stays);
        follows(stays, gone);
        block(gone, blocked);

        jdbc.update("DELETE FROM app_user WHERE id = ?", gone.id());

        for (String rows : List.of("community_profile WHERE user_id", "community_follow WHERE follower_id",
                "community_follow WHERE member_id", "community_block WHERE blocker_id",
                "community_follow_notice WHERE member_id", "community_follow_notice WHERE follower_id")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + rows + " = ?", Long.class, gone.id())).as(rows)
                    .isZero();
        }
        assertThat(page(stays, stays).getBody()).containsEntry("followerCount", 0).containsEntry("followingCount", 0);
    }

    private List<String> followTitles(Person member) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(member.token());
        headers.set(HttpHeaders.ACCEPT_LANGUAGE, "en");
        Map<?, ?> body = restTemplate.exchange("/api/v1/notifications", HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(headers), Map.class).getBody();
        return ((List<?>) body.get("items")).stream().map(Map.class::cast)
                .filter(item -> "new_follower".equals(item.get("type"))).map(item -> (String) item.get("title")).toList();
    }
}
