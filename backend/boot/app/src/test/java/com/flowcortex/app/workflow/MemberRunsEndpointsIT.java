package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.WorkflowView;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@code GET /api/v1/runs} on the real app: the signed-in user's own runs, newest first. Each test
 * signs in as users it just created, so every run listed is one the test seeded.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
class MemberRunsEndpointsIT extends AbstractWorkflowHttpIT {

    private static final Instant NINE = Instant.parse("2026-10-19T09:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    record PageView<T>(List<T> items, int page, int size, long total) {
    }

    record MemberRunItem(
            UUID id, UUID workflowId, String workflowName, String input, String status, Instant startedAt,
            Instant finishedAt) {
    }

    record ProblemView(int status, Map<String, String> errors, List<Object> items) {
    }

    private static final ParameterizedTypeReference<PageView<MemberRunItem>> RUN_PAGE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ProblemView> PROBLEM =
            new ParameterizedTypeReference<>() {
            };

    @Test
    void aMemberSeesOnlyTheirOwnRunsNewestFirst() {
        UserView admin = newUser("member-runs-admin");
        UserView memberA = newMember(admin, "member-a");
        UserView memberB = newMember(admin, "member-b");
        WorkflowView workflow = newWorkflow(admin.id(), true, new NewWorkflowStep("only", "echo", null));
        UUID first = seedRun(workflow.id(), memberA.id(), "completed", "douyin_p1.mp4", NINE);
        seedRun(workflow.id(), memberB.id(), "completed", "douyin_p2.mp4", NINE.plusSeconds(120));
        UUID second = seedRun(workflow.id(), memberA.id(), "running", "douyin_p3.mp4", NINE.plusSeconds(300));

        ResponseEntity<PageView<MemberRunItem>> response = getPage("/api/v1/runs", loginAs(memberA), RUN_PAGE);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        PageView<MemberRunItem> page = response.getBody();
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.items()).extracting(MemberRunItem::id).containsExactly(second, first);
        MemberRunItem older = page.items().get(1);
        assertThat(older.workflowId()).isEqualTo(workflow.id());
        assertThat(older.workflowName()).isEqualTo(workflow.name());
        assertThat(older.input()).isEqualTo("douyin_p1.mp4");
        assertThat(older.status()).isEqualTo("completed");
        assertThat(older.startedAt()).isEqualTo(NINE);
        assertThat(older.finishedAt()).isEqualTo(NINE.plusSeconds(1));
        assertThat(page.items().get(0).status()).isEqualTo("running");
        assertThat(page.items().get(0).finishedAt()).isNull();
        assertThat(getPage("/api/v1/runs", loginAs(admin), RUN_PAGE).getBody().total())
                .as("an administrator lists only their own runs").isZero();
    }

    @Test
    void theStatusFilterListsOnlyThatStatus() {
        UserView admin = newUser("member-filter-admin");
        UserView member = newMember(admin, "member-filter");
        WorkflowView workflow = newWorkflow(admin.id(), true, new NewWorkflowStep("only", "echo", null));
        seedRun(workflow.id(), member.id(), "completed", "seed", NINE);
        UUID failed = seedRun(workflow.id(), member.id(), "error", "seed", NINE.plusSeconds(60));

        PageView<MemberRunItem> page = getPage("/api/v1/runs?status=error", loginAs(member), RUN_PAGE).getBody();

        assertThat(page.items()).extracting(MemberRunItem::id).containsExactly(failed);
        assertThat(page.total()).isEqualTo(1);
    }

    @Test
    void theSecondPageHoldsTheOldestRuns() {
        UserView admin = newUser("member-paging-admin");
        UserView member = newMember(admin, "member-paging");
        WorkflowView workflow = newWorkflow(admin.id(), true, new NewWorkflowStep("only", "echo", null));
        List<UUID> oldestFirst = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            oldestFirst.add(seedRun(workflow.id(), member.id(), "completed", "seed", NINE.plusSeconds(i)));
        }

        PageView<MemberRunItem> page = getPage("/api/v1/runs?page=1", loginAs(member), RUN_PAGE).getBody();

        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.total()).isEqualTo(25);
        assertThat(page.items()).extracting(MemberRunItem::id)
                .containsExactlyElementsOf(oldestFirst.subList(0, 5).reversed());
    }

    @Test
    void anUnknownStatusIsA400ProblemNamingTheStatus() {
        UserView admin = newUser("member-invalid-admin");
        String token = loginAs(newMember(admin, "member-invalid"));

        ResponseEntity<ProblemView> response = getPage("/api/v1/runs?status=done", token, PROBLEM);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(response.getBody().errors()).containsKey("status");
        assertThat(response.getBody().items()).isNull();
    }

    private UserView newMember(UserView admin, String prefix) {
        return userService.createUser(admin.id(), uniqueEmail(prefix), "password123", prefix, "MEMBER");
    }

    private <T> ResponseEntity<T> getPage(String path, String token, ParameterizedTypeReference<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), type);
    }

    private UUID seedRun(UUID workflowId, UUID ownerId, String status, String input, Instant startedAt) {
        UUID runId = UUID.randomUUID();
        Timestamp finishedAt = "running".equals(status) ? null : Timestamp.from(startedAt.plusSeconds(1));
        jdbc.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at, finished_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                runId, workflowId, ownerId, status, input, Timestamp.from(startedAt), finishedAt);
        return runId;
    }
}
