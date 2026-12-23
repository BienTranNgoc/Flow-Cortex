package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.flowcortex.jobs.api.ClusterJob;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.infrastructure.WorkflowScheduleRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * H3 clip-guard enforcement on scheduled runs and interactive schedule actions.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
                "flowcortex.workflow.schedules.enabled=true",
                "flowcortex.clip-guard.provider=h3",
                "flowcortex.clip-guard.geoip-db-path=${user.dir}/../../modules/workflow/src/test/resources/geoip/test-country.mmdb",
                "flowcortex.workflow.reaper-interval-ms=3600000"
        })
@AutoConfigureTestRestTemplate
class ScheduleClipGuardIT extends AbstractWorkflowHttpIT {

    private static final String KOREA = "203.0.113.9";
    private static final String VIETNAM = "192.0.2.5";
    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkflowScheduleRepository schedules;

    @Autowired
    private List<ClusterJob> clusterJobs;

    @Test
    void scheduledTickAtDailyClipLimitFailsFireKeepsScheduleActiveAndEmitsOneNotification() {
        UserView owner = newUser("sched-clip-limit");
        UUID workflowId = clipWorkflow(owner);
        seedCountedClaims(owner.id(), 5);
        UUID scheduleId = schedules.upsert(UUID.randomUUID(), owner.id(), workflowId, "daily", null, null,
                LocalTime.of(8, 0), "Asia/Ho_Chi_Minh", true,
                Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MICROS), "hello", false,
                Instant.now()).getId();

        tick().run();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflowId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ?", Long.class,
                owner.id())).isEqualTo(5);
        assertThat(jdbc.queryForMap("SELECT status, pause_reason FROM workflow_schedule WHERE id = ?", scheduleId))
                .containsEntry("status", "active").containsEntry("pause_reason", null);
        List<Map<String, Object>> fires = jdbc.queryForList(
                "SELECT status, error_code FROM workflow_schedule_fire WHERE schedule_id = ?", scheduleId);
        assertThat(fires).hasSize(1);
        assertThat(fires.getFirst()).containsEntry("status", "failed").containsEntry("error_code", "CLIP_DAILY_LIMIT");
        await().atMost(WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM notification WHERE user_id = ? AND type = 'schedule_failed'", Long.class,
                owner.id())).isEqualTo(1));
    }

    @Test
    void interactiveScheduleCreateResumeAndRunNowFromBlockedRegionReturn403ClipRegionBlocked() {
        UserView owner = newUser("sched-clip-region");
        String token = loginAs(owner);
        UUID workflowId = clipWorkflow(owner);
        Map<String, Object> daily = Map.of("frequency", "daily", "time", "08:00", "input", "hello");

        ResponseEntity<Map> blockedCreate = exchange(HttpMethod.PUT, schedulePath(workflowId), token, KOREA, daily);
        assertThat(blockedCreate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(blockedCreate.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_schedule WHERE workflow_id = ?", Long.class,
                workflowId)).isZero();

        ResponseEntity<Map> created = exchange(HttpMethod.PUT, schedulePath(workflowId), token, VIETNAM, daily);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(created.getBody()).containsEntry("status", "active");

        ResponseEntity<Map> paused = exchange(HttpMethod.POST, schedulePath(workflowId) + "/pause", token, VIETNAM,
                null);
        assertThat(paused.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(paused.getBody()).containsEntry("status", "paused");

        ResponseEntity<Map> blockedResume = exchange(HttpMethod.POST, schedulePath(workflowId) + "/resume", token,
                KOREA, null);
        assertThat(blockedResume.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(blockedResume.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_schedule WHERE workflow_id = ? AND owner_id = ?",
                String.class, workflowId, owner.id())).isEqualTo("paused");

        ResponseEntity<Map> resumed = exchange(HttpMethod.POST, schedulePath(workflowId) + "/resume", token, VIETNAM,
                null);
        assertThat(resumed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resumed.getBody()).containsEntry("status", "active");

        ResponseEntity<Map> blockedRunNow = exchange(HttpMethod.POST, schedulePath(workflowId) + "/run-now", token,
                KOREA, null);
        assertThat(blockedRunNow.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(blockedRunNow.getBody()).containsEntry("code", "CLIP_REGION_BLOCKED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workflow_run WHERE workflow_id = ?", Long.class,
                workflowId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_run_claim WHERE owner_id = ?", Long.class,
                owner.id())).isZero();
    }

    private UUID clipWorkflow(UserView owner) {
        return newWorkflow(owner.id(), false, new NewWorkflowStep("say", "echo", null),
                new NewWorkflowStep("clip", "generate_video", null)).id();
    }

    private void seedCountedClaims(UUID owner, int n) {
        for (int i = 0; i < n; i++) {
            jdbc.update("INSERT INTO clip_run_claim (id, owner_id, claimed_at) VALUES (?, ?, now())",
                    UUID.randomUUID(), owner);
        }
    }

    private ClusterJob tick() {
        return clusterJobs.stream().filter(job -> "workflow.schedule-tick".equals(job.name())).findFirst()
                .orElseThrow(() -> new AssertionError("workflow.schedule-tick is not registered"));
    }

    private ResponseEntity<Map> exchange(HttpMethod method, String path, String token, String clientIp, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set("X-Forwarded-For", clientIp);
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
    }

    private static String schedulePath(UUID workflowId) {
        return "/api/v1/workflows/" + workflowId + "/schedule";
    }
}
