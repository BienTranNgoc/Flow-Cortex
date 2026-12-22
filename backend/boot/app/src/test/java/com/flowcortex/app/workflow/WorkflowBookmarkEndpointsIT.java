package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The save flag as the member UI reads it: the bookmark routes, and {@code bookmarked} on the list and the detail
 * answers, over HTTP.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
class WorkflowBookmarkEndpointsIT extends AbstractWorkflowHttpIT {

    private static final String WORKFLOWS = "/api/v1/workflows";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void savingTwiceAnswersTrueBothTimes() {
        UserView ana = newUser("bme-put-true-ana");
        UserView ben = member(ana, "bme-put-true-ben");
        UUID workflowId = publicWorkflow(ana);
        String token = loginAs(ben);

        ResponseEntity<Map> first = put(workflowId, token, true);
        ResponseEntity<Map> second = put(workflowId, token, true);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody()).isEqualTo(Map.of("bookmarked", true));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).isEqualTo(Map.of("bookmarked", true));
        assertThat(rowsOf(ben, workflowId)).isEqualTo(1);
    }

    @Test
    void unsavingTwiceAnswersFalseBothTimes() {
        UserView ana = newUser("bme-put-false-ana");
        UserView ben = member(ana, "bme-put-false-ben");
        UUID workflowId = publicWorkflow(ana);
        String token = loginAs(ben);
        put(workflowId, token, true);

        ResponseEntity<Map> first = put(workflowId, token, false);
        ResponseEntity<Map> second = put(workflowId, token, false);

        assertThat(first.getBody()).isEqualTo(Map.of("bookmarked", false));
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).isEqualTo(Map.of("bookmarked", false));
        assertThat(rowsOf(ben, workflowId)).isZero();
    }

    @Test
    void theFlagReadsBackWhatWasSet() {
        UserView ana = newUser("bme-get-ana");
        UserView ben = member(ana, "bme-get-ben");
        UUID workflowId = publicWorkflow(ana);
        String token = loginAs(ben);

        assertThat(call(HttpMethod.GET, bookmarkPath(workflowId), token, null).getBody())
                .isEqualTo(Map.of("bookmarked", false));
        put(workflowId, token, true);
        assertThat(call(HttpMethod.GET, bookmarkPath(workflowId), token, null).getBody())
                .isEqualTo(Map.of("bookmarked", true));
    }

    @Test
    void theSavedListIsNewestSavedFirst() {
        UserView ana = newUser("bme-order-ana");
        UserView ben = member(ana, "bme-order-ben");
        UUID first = publicWorkflow(ana);
        UUID second = publicWorkflow(ana);
        UUID third = publicWorkflow(ana);
        String token = loginAs(ben);
        put(first, token, true);
        put(second, token, true);
        put(third, token, true);

        ResponseEntity<Map> page = call(HttpMethod.GET, WORKFLOWS + "/bookmarked", token, null);

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> items = (List<Map>) page.getBody().get("data");
        assertThat(items).extracting(item -> ((Map) item.get("workflow")).get("id"))
                .containsExactly(third.toString(), second.toString(), first.toString());
        assertThat(items).allSatisfy(item -> assertThat(((Map) item.get("workflow")).get("bookmarked")).isEqualTo(true));
        assertThat(((Map) page.getBody().get("meta")).get("total")).isEqualTo(3);
    }

    @Test
    void theListAndTheDetailCarryTheFlag() {
        UserView ana = newUser("bme-flag-ana");
        UserView ben = member(ana, "bme-flag-ben");
        UUID saved = publicWorkflow(ana);
        UUID other = publicWorkflow(ana);
        String token = loginAs(ben);
        put(saved, token, true);

        List<Map> listed = (List<Map>) restTemplate.exchange(WORKFLOWS, HttpMethod.GET,
                new HttpEntity<>(null, bearer(token)), List.class).getBody();

        assertThat(flagIn(listed, saved)).isEqualTo(true);
        assertThat(flagIn(listed, other)).isEqualTo(false);
        assertThat(call(HttpMethod.GET, WORKFLOWS + "/" + saved, token, null).getBody())
                .containsEntry("bookmarked", true);
        assertThat(call(HttpMethod.GET, WORKFLOWS + "/" + other, token, null).getBody())
                .containsEntry("bookmarked", false);
    }

    @Test
    void aWorkflowThatLeftTheMembersSightIs404AndDroppedFromTheSavedList() {
        UserView ana = newUser("bme-hidden-ana");
        UserView ben = member(ana, "bme-hidden-ben");
        UUID workflowId = publicWorkflow(ana);
        UUID kept = publicWorkflow(ana);
        String token = loginAs(ben);
        put(workflowId, token, true);
        put(kept, token, true);

        jdbc.update("UPDATE workflow SET visibility = 'private' WHERE id = ?", workflowId);

        assertThat(put(workflowId, token, true).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, bookmarkPath(workflowId), token, null).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        ResponseEntity<Map> page = call(HttpMethod.GET, WORKFLOWS + "/bookmarked", token, null);
        assertThat((List<Map>) page.getBody().get("data"))
                .extracting(item -> ((Map) item.get("workflow")).get("id")).containsExactly(kept.toString());
        assertThat(((Map) page.getBody().get("meta")).get("total")).isEqualTo(1);
    }

    @Test
    void anotherMemberSeesFalseForAWorkflowSomeoneElseSaved() {
        UserView ana = newUser("bme-two-ana");
        UserView ben = member(ana, "bme-two-ben");
        UserView cleo = member(ana, "bme-two-cleo");
        UUID workflowId = publicWorkflow(ana);
        put(workflowId, loginAs(ben), true);
        String cleoToken = loginAs(cleo);

        assertThat(call(HttpMethod.GET, WORKFLOWS + "/" + workflowId, cleoToken, null).getBody())
                .containsEntry("bookmarked", false);
        assertThat(call(HttpMethod.GET, bookmarkPath(workflowId), cleoToken, null).getBody())
                .isEqualTo(Map.of("bookmarked", false));
    }

    @Test
    void anUpdateAnswerCarriesFalseWhileTheNextReadCarriesTrue() {
        UserView ana = newUser("bme-update-ana");
        UUID workflowId = publicWorkflow(ana);
        String token = loginAs(ana);
        put(workflowId, token, true);

        ResponseEntity<Map> updated = call(HttpMethod.PATCH, WORKFLOWS + "/" + workflowId, token,
                Map.of("name", "Renamed " + UUID.randomUUID()));

        assertThat(updated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updated.getBody()).containsEntry("bookmarked", false);
        assertThat(call(HttpMethod.GET, WORKFLOWS + "/" + workflowId, token, null).getBody())
                .containsEntry("bookmarked", true);
    }

    @Test
    void theListCostsTheSameNumberOfStatementsForOneAndForThirtyVisibleWorkflows() {
        UserView author = newUser("bme-count-author");
        UserView viewer = member(author, "bme-count-viewer");
        String viewerToken = loginAs(viewer);
        pointedPublicWorkflow(author);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        listWorkflows(viewerToken);

        long one = statementsOfOneList(statistics, viewerToken);
        for (int i = 0; i < 29; i++) {
            pointedPublicWorkflow(author);
        }
        long thirty = statementsOfOneList(statistics, viewerToken);

        assertThat(thirty).isEqualTo(one);
    }

    /** The counter is global, so nothing else is sent between the clear and the read. */
    private long statementsOfOneList(Statistics statistics, String token) {
        statistics.clear();
        listWorkflows(token);
        return statistics.getPrepareStatementCount();
    }

    private ResponseEntity<List> listWorkflows(String token) {
        return restTemplate.exchange(WORKFLOWS, HttpMethod.GET, new HttpEntity<>(null, bearer(token)), List.class);
    }

    /**
     * A public workflow of {@code owner} that other members are served through its published pointer, which the
     * list reads for every workflow in one statement; a live draft would cost one statement per workflow and hide
     * what this test measures.
     */
    private UUID pointedPublicWorkflow(UserView owner) {
        UUID workflowId = publicWorkflow(owner);
        ResponseEntity<Map> pointed = call(HttpMethod.PATCH, WORKFLOWS + "/" + workflowId, loginAs(owner),
                Map.of("name", "Pointed " + UUID.randomUUID()));
        assertThat(pointed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pointed.getBody().get("publishedVersionId")).isNotNull();
        return workflowId;
    }

    private static Object flagIn(List<Map> listed, UUID workflowId) {
        return listed.stream().filter(item -> workflowId.toString().equals(item.get("id"))).findFirst()
                .orElseThrow().get("bookmarked");
    }

    private int rowsOf(UserView user, UUID workflowId) {
        return jdbc.queryForObject("SELECT count(*) FROM workflow_bookmark WHERE user_id = ? AND workflow_id = ?",
                Integer.class, user.id(), workflowId);
    }

    private UUID publicWorkflow(UserView owner) {
        return newWorkflow(owner.id(), true, new NewWorkflowStep("only", "echo", null)).id();
    }

    private UserView member(UserView creator, String prefix) {
        return userService.createUser(creator.id(), uniqueEmail(prefix), "password123", "Member", "MEMBER");
    }

    private static String bookmarkPath(UUID workflowId) {
        return WORKFLOWS + "/" + workflowId + "/bookmark";
    }

    private ResponseEntity<Map> put(UUID workflowId, String token, boolean bookmarked) {
        return call(HttpMethod.PUT, bookmarkPath(workflowId), token, Map.of("bookmarked", bookmarked));
    }

    private ResponseEntity<Map> call(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = bearer(token);
        if (body != null) {
            headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private static HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }
}
