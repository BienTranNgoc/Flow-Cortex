package com.flowcortex.app.workflow;

import static com.flowcortex.app.workflow.SchedulesEndpointsIT.call;
import static com.flowcortex.app.workflow.SchedulesEndpointsIT.schedulePath;
import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * {@code GET /api/v1/schedules} with the switch on, against the real app. The app's clock is pinned (as in
 * {@link SchedulesEndpointsIT}) so the next fire of each schedule, and with it the order, is exact.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
        "flowcortex.workflow.schedules.enabled=true",
        "flowcortex.workflow.reaper-interval-ms=3600000"})
@AutoConfigureTestRestTemplate
@Import(SchedulesEndpointsIT.Clocks.class)
class SchedulesListIT extends AbstractWorkflowHttpIT {

    private static final String LIST = "/api/v1/schedules";
    /** A Saturday, 09:00 in Asia/Ho_Chi_Minh. */
    private static final Instant SATURDAY_0900 = Instant.parse("2030-11-16T02:00:00Z");

    @Autowired
    private SchedulesEndpointsIT.PinnedClock clock;

    @AfterEach
    void unpin() {
        clock.unpin();
    }

    @Test
    void listsOnlyTheCallersRowsActiveBySoonestFireThenPausedWithTheWorkflowName() {
        UserView member = newUser("sched-list-own");
        UserView other = newUser("sched-list-other");
        WorkflowView first = textWorkflow(member);
        WorkflowView second = textWorkflow(member);
        WorkflowView third = textWorkflow(member);
        String token = loginAs(member);
        String otherToken = loginAs(other);
        publish(first.id(), token);
        clock.pin(SATURDAY_0900);
        put(first.id(), token, Map.of("frequency", "daily", "time", "09:00"));
        put(second.id(), token, Map.of("frequency", "daily", "time", "08:00"));
        put(third.id(), token, Map.of("frequency", "daily", "time", "08:00", "active", false));
        put(first.id(), otherToken, Map.of("frequency", "daily", "time", "07:00"));

        ResponseEntity<Map> response = list(token, "");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> items = items(response);
        assertThat(items).extracting(item -> item.get("workflowId"))
                .containsExactly(second.id().toString(), first.id().toString(), third.id().toString());
        assertThat(items).extracting(item -> item.get("workflowName"))
                .containsExactly(second.name(), first.name(), third.name());
        assertThat(items).extracting(item -> item.get("status")).containsExactly("active", "active", "paused");
        assertThat(items.getFirst()).containsEntry("frequency", "daily").containsEntry("time", "08:00")
                .containsEntry("nextRunLocal", "2030-11-17T08:00:00+07:00");
        assertThat(response.getBody()).containsEntry("total", 3).containsEntry("page", 0).containsEntry("size", 20);
    }

    @Test
    void theStatusFilterListsOnlyThatStatusAndCountsOnlyIt() {
        UserView member = newUser("sched-list-filter");
        WorkflowView active = textWorkflow(member);
        WorkflowView paused = textWorkflow(member);
        String token = loginAs(member);
        put(active.id(), token, Map.of("frequency", "daily", "time", "08:00"));
        put(paused.id(), token, Map.of("frequency", "daily", "time", "08:00", "active", false));

        ResponseEntity<Map> onlyPaused = list(token, "?status=paused");
        ResponseEntity<Map> onlyActive = list(token, "?status=active");

        assertThat(items(onlyPaused)).extracting(item -> item.get("workflowId"))
                .containsExactly(paused.id().toString());
        assertThat(onlyPaused.getBody()).containsEntry("total", 1);
        assertThat(items(onlyActive)).extracting(item -> item.get("workflowId"))
                .containsExactly(active.id().toString());
        assertThat(onlyActive.getBody()).containsEntry("total", 1);
    }

    @Test
    void aBadStatusIs400NamingStatusInTheCallersLanguage() {
        String token = loginAs(newUser("sched-list-status"));

        ResponseEntity<Map> english = call(restTemplate, HttpMethod.GET, LIST + "?status=stopped", token, null, "en");
        ResponseEntity<Map> vietnamese = call(restTemplate, HttpMethod.GET, LIST + "?status=stopped", token, null,
                "vi");

        assertThat(english.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) english.getBody().get("errors"))
                .containsOnlyKeys("status").containsEntry("status", "status must be active or paused");
        assertThat(vietnamese.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) vietnamese.getBody().get("errors"))
                .containsOnlyKeys("status").containsEntry("status", "status phải là active hoặc paused");
    }

    @Test
    void aSizeOver100AndANegativePageAre400NamingTheParameter() {
        String token = loginAs(newUser("sched-list-size"));

        ResponseEntity<Map> tooLarge = list(token, "?size=101");
        ResponseEntity<Map> zeroSize = list(token, "?size=0");
        ResponseEntity<Map> negativePage = list(token, "?page=-1");

        assertThat(tooLarge.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) tooLarge.getBody().get("errors")).containsKey("size");
        assertThat(zeroSize.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) zeroSize.getBody().get("errors")).containsKey("size");
        assertThat(negativePage.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((Map<String, Object>) negativePage.getBody().get("errors")).containsKey("page");
    }

    @Test
    void aWorkflowMadePrivateDisappearsFromTheListAndTheTotalThenReturns() {
        UserView owner = newUser("sched-list-private-owner");
        UserView member = newUser("sched-list-private-member");
        WorkflowView workflow = textWorkflow(owner);
        String ownerToken = loginAs(owner);
        String memberToken = loginAs(member);
        publish(workflow.id(), ownerToken);
        put(workflow.id(), memberToken, Map.of("frequency", "daily", "time", "08:00"));

        setVisibility(workflow.id(), ownerToken, "private");
        ResponseEntity<Map> hidden = list(memberToken, "");
        publish(workflow.id(), ownerToken);
        ResponseEntity<Map> back = list(memberToken, "");

        assertThat(items(hidden)).isEmpty();
        assertThat(hidden.getBody()).containsEntry("total", 0);
        assertThat(items(back)).extracting(item -> item.get("workflowId")).containsExactly(workflow.id().toString());
        assertThat(back.getBody()).containsEntry("total", 1);
    }

    @Test
    void aDeletedWorkflowDisappearsFromTheListAndTheTotal() {
        UserView member = newUser("sched-list-deleted");
        WorkflowView kept = textWorkflow(member);
        WorkflowView doomed = textWorkflow(member);
        String token = loginAs(member);
        put(kept.id(), token, Map.of("frequency", "daily", "time", "08:00"));
        put(doomed.id(), token, Map.of("frequency", "daily", "time", "08:00", "active", false));

        ResponseEntity<Map> deleted = call(restTemplate, HttpMethod.DELETE, "/api/v1/workflows/" + doomed.id(), token,
                null, null);
        ResponseEntity<Map> response = list(token, "");

        assertThat(deleted.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(items(response)).extracting(item -> item.get("workflowId")).containsExactly(kept.id().toString());
        assertThat(response.getBody()).containsEntry("total", 1);
    }

    @Test
    void pagesCarryTheTotalOfAllListedRows() {
        UserView member = newUser("sched-list-page");
        String token = loginAs(member);
        clock.pin(SATURDAY_0900);
        for (String time : List.of("08:00", "10:00", "11:00")) {
            put(textWorkflow(member).id(), token, Map.of("frequency", "daily", "time", time));
        }

        // At 09:00 local the order is 10:00, 11:00 today, then 08:00 tomorrow.
        ResponseEntity<Map> second = list(token, "?page=1&size=2");

        assertThat(items(second)).hasSize(1).first().satisfies(item -> assertThat(item).containsEntry("time", "08:00"));
        assertThat(second.getBody()).containsEntry("total", 3).containsEntry("page", 1).containsEntry("size", 2);
    }

    @Test
    void aMemberWithNoScheduleGetsAnEmptyPage() {
        ResponseEntity<Map> response = list(loginAs(newUser("sched-list-empty")), "");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(items(response)).isEmpty();
        assertThat(response.getBody()).containsEntry("total", 0);
    }

    @Test
    void withoutATokenTheAnswerIs401() {
        ResponseEntity<Map> response = restTemplate.getForEntity(LIST, Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aFirstStepFetchVideoWorkflowIsListedLikeItsRealScheduleAnswer() {
        UserView member = newUser("sched-list-link");
        UUID workflowId = newWorkflow(member.id(), false, new NewWorkflowStep("fetch", "fetch_video", null)).id();
        String token = loginAs(member);
        ResponseEntity<Map> put = call(restTemplate, HttpMethod.PUT, schedulePath(workflowId), token,
                Map.of("frequency", "daily", "time", "08:00", "input", "https://example.com/watch?v=1"), null);

        ResponseEntity<Map> response = list(token, "");

        assertThat(put.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(items(response)).hasSize(1).first().satisfies(item -> assertThat(item)
                .containsEntry("workflowId", workflowId.toString()).containsEntry("status", "active")
                .containsEntry("input", "https://example.com/watch?v=1"));
    }

    private WorkflowView textWorkflow(UserView owner) {
        return newWorkflow(owner.id(), false, new NewWorkflowStep("only", "echo", null));
    }

    private void publish(UUID workflowId, String ownerToken) {
        assertThat(setVisibility(workflowId, ownerToken, "public").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> setVisibility(UUID workflowId, String ownerToken, String visibility) {
        return call(restTemplate, HttpMethod.PATCH, "/api/v1/workflows/" + workflowId + "/visibility", ownerToken,
                Map.of("visibility", visibility), null);
    }

    private void put(UUID workflowId, String token, Map<String, Object> body) {
        ResponseEntity<Map> response = call(restTemplate, HttpMethod.PUT, schedulePath(workflowId), token, body, null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private ResponseEntity<Map> list(String token, String query) {
        return call(restTemplate, HttpMethod.GET, LIST + query, token, null, null);
    }

    private static List<Map<String, Object>> items(ResponseEntity<Map> response) {
        return (List<Map<String, Object>>) response.getBody().get("items");
    }
}
