package com.flowcortex.app.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Rating an answer over HTTP: set, change, remove, and every refusal. */
@ChatIt
class ChatFeedbackIT extends ChatItSupport {

    record Rating(String verdict, String reason) {
    }

    record Rated(UUID id, Rating feedback) {
    }

    @Test
    void aRatingIsStoredOncePerMessageChangedAndRemoved() {
        UserView owner = member("rate-happy");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        seedMessage(conversation, 1, "user", "q", "done");
        UUID answer = seedMessage(conversation, 2, "assistant", "a", "done");

        ResponseEntity<Rating> up = rate(token, conversation, answer, new Rating("up", null), Rating.class);
        ResponseEntity<Rating> down = rate(token, conversation, answer, new Rating("down", "  sai giá  "),
                Rating.class);

        assertThat(up.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(up.getBody()).isEqualTo(new Rating("up", null));
        assertThat(down.getBody()).isEqualTo(new Rating("down", "sai giá"));
        assertThat(rows("chat_message_feedback", "message_id", answer)).isEqualTo(1);
        Rated[] thread = thread(token, conversation);
        assertThat(thread[0].feedback()).isNull();
        assertThat(thread[1].feedback()).isEqualTo(new Rating("down", "sai giá"));

        assertThat(unrate(token, conversation, answer, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(unrate(token, conversation, answer, Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(thread(token, conversation)[1].feedback()).isNull();
    }

    @Test
    void anotherMemberOrAGuestCannotRateOrRemoveARating() {
        UserView owner = member("rate-owner");
        String token = login(owner.email());
        String stranger = login(member("rate-stranger").email());
        UUID conversation = conversation(owner.id(), "Private");
        UUID answer = seedMessage(conversation, 1, "assistant", "a", "done");
        rate(token, conversation, answer, new Rating("up", null), Rating.class);

        ResponseEntity<Problem> rated = rate(stranger, conversation, answer, new Rating("down", null), Problem.class);
        ResponseEntity<Problem> removed = unrate(stranger, conversation, answer, Problem.class);
        ResponseEntity<String> guest = restTemplate.exchange(url(conversation, answer), HttpMethod.PUT,
                new HttpEntity<>(new Rating("down", null)), String.class);

        assertThat(rated.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rated.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-conversation-not-found"));
        assertThat(removed.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(guest.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(thread(token, conversation)[0].feedback()).isEqualTo(new Rating("up", null));
    }

    @Test
    void onlyAFinishedAnswerOfThisConversationCanBeRatedWithAValidBody() {
        UserView owner = member("rate-refused");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID other = conversation(owner.id(), "Other");
        UUID question = seedMessage(conversation, 1, "user", "q", "done");
        UUID failed = seedMessage(conversation, 2, "assistant", "", "failed");
        UUID answer = seedMessage(conversation, 3, "assistant", "a", "stopped");

        for (UUID id : new UUID[] {question, failed}) {
            ResponseEntity<Problem> refused = rate(token, conversation, id, new Rating("up", null), Problem.class);
            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(refused.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-message-not-rateable"));
        }
        assertThat(rate(token, other, answer, new Rating("up", null), Problem.class).getBody().type())
                .isEqualTo(PROBLEMS.resolve("chat-message-not-found"));
        assertThat(rate(token, conversation, answer, new Rating("meh", "x".repeat(501)), Problem.class).getBody()
                .errors()).containsOnlyKeys("verdict", "reason");
        assertThat(rate(token, conversation, answer, new Rating("up", "x".repeat(500)), Rating.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void anAnswerAnEditReplacedCannotBeRated() {
        UserView owner = member("rate-replaced");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID answer = seedMessage(conversation, 1, "assistant", "a", "done");
        jdbcTemplate.update("UPDATE chat_message SET superseded_at = now() WHERE id = ?", answer);

        ResponseEntity<Problem> refused = rate(token, conversation, answer, new Rating("up", null), Problem.class);

        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(refused.getBody().type()).isEqualTo(PROBLEMS.resolve("chat-message-not-rateable"));
        assertThat(rows("chat_message_feedback", "message_id", answer)).isZero();
    }

    @Test
    void deletingTheConversationDeletesItsRatings() {
        UserView owner = member("rate-delete");
        String token = login(owner.email());
        UUID conversation = conversation(owner.id(), "Thread");
        UUID answer = seedMessage(conversation, 1, "assistant", "a", "done");
        rate(token, conversation, answer, new Rating("up", null), Rating.class);

        restTemplate.exchange(BASE + "/" + conversation, HttpMethod.DELETE, new HttpEntity<>(bearer(token)),
                Void.class);

        assertThat(rows("chat_message_feedback", "message_id", answer)).isZero();
    }

    private static String url(UUID conversation, UUID message) {
        return BASE + "/" + conversation + "/messages/" + message + "/feedback";
    }

    private <T> ResponseEntity<T> rate(String token, UUID conversation, UUID message, Rating body, Class<T> type) {
        return restTemplate.exchange(url(conversation, message), HttpMethod.PUT,
                new HttpEntity<>(body, bearer(token)), type);
    }

    private <T> ResponseEntity<T> unrate(String token, UUID conversation, UUID message, Class<T> type) {
        return restTemplate.exchange(url(conversation, message), HttpMethod.DELETE,
                new HttpEntity<>(bearer(token)), type);
    }

    private Rated[] thread(String token, UUID conversation) {
        return restTemplate.exchange(BASE + "/" + conversation + "/messages", HttpMethod.GET,
                new HttpEntity<>(bearer(token)), Rated[].class).getBody();
    }
}
