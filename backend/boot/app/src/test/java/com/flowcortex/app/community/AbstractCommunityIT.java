package com.flowcortex.app.community;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.app.workflow.AbstractWorkflowHttpIT;
import com.flowcortex.user.api.UserView;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** Members with and without a page, and the calls the community ITs share. */
abstract class AbstractCommunityIT extends AbstractWorkflowHttpIT {

    protected static final String MEMBERS = "/api/v1/community/members/";
    protected static final String ME = "/api/v1/community/me";

    @Autowired
    protected JdbcTemplate jdbc;

    /** The default client sleeps through a 429's Retry-After and asks again; this one returns the answer. */
    @BeforeEach
    void readEveryAnswerOnce() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    protected record Person(UUID id, String email, String username, String token) {
    }

    /** A member with a username whose page is still off. */
    protected Person privatePerson(String name) {
        UserView user = newUser(name);
        String username = "u" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        jdbc.update("UPDATE app_user SET username = ? WHERE id = ?", username, user.id());
        return new Person(user.id(), user.email(), username, loginAs(user));
    }

    /** A member whose page is on, for signed-in members only. */
    protected Person person(String name) {
        Person person = privatePerson(name);
        publish(person, false);
        return person;
    }

    protected void publish(Person person, boolean openToVisitors) {
        assertThat(call(HttpMethod.PUT, ME, person.token(),
                Map.of("enabled", true, "openToVisitors", openToVisitors, "bio", "Hello")).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    protected void privacy(Person person, String key, String value) {
        assertThat(call(HttpMethod.PATCH, "/api/v1/auth/profile/preferences/privacy", person.token(),
                Map.of(key, value)).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    protected ResponseEntity<Map> follow(Person follower, Person member) {
        return call(HttpMethod.PUT, MEMBERS + member.username() + "/follow", follower.token(), null);
    }

    protected void follows(Person follower, Person member) {
        assertThat(follow(follower, member).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    protected ResponseEntity<Map> block(Person blocker, Person blocked) {
        return call(HttpMethod.POST, MEMBERS + blocked.username() + "/block", blocker.token(), null);
    }

    /** A null reader is a visitor. */
    protected ResponseEntity<Map> page(Person reader, Person member) {
        return page(reader, member.username());
    }

    protected ResponseEntity<Map> page(Person reader, String username) {
        return call(HttpMethod.GET, MEMBERS + username, reader == null ? null : reader.token(), null);
    }

    protected ResponseEntity<Map> list(Person reader, Person member, String side) {
        return call(HttpMethod.GET, MEMBERS + member.username() + "/" + side,
                reader == null ? null : reader.token(), null);
    }

    @SuppressWarnings("unchecked")
    protected static List<String> usernames(ResponseEntity<Map> list) {
        assertThat(list.getStatusCode()).isEqualTo(HttpStatus.OK);
        return ((List<Map<String, Object>>) list.getBody().get("items")).stream()
                .map(item -> (String) item.get("username")).toList();
    }

    /** What a refusal says besides the address that was asked for and the request's own id. */
    protected static Map<String, Object> refusal(ResponseEntity<Map> response) {
        Map<String, Object> body = new TreeMap<>(response.getBody());
        body.keySet().removeAll(List.of("instance", "requestId", "traceId", "timestamp"));
        body.put("status code", response.getStatusCode().value());
        return body;
    }

    protected ResponseEntity<Map> call(HttpMethod method, String path, String token, Object body) {
        return call(method, path, token, body, Map.class);
    }

    protected <T> ResponseEntity<T> call(HttpMethod method, String path, String token, Object body, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), type);
    }
}
