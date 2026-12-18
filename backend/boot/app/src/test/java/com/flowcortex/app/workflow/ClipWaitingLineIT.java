package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.media.api.MediaJobProgressed;
import com.flowcortex.media.api.MediaProgress;
import com.flowcortex.media.api.VendorWait;
import com.flowcortex.realtime.api.RealtimeEvents;
import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunStepVendorWaitView;
import com.flowcortex.workflow.api.WorkflowView;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * A clip provider's wait state from a worker heartbeat to the run response on a real database: stored for the running
 * clip step, published to the run page once however often the worker repeats it, and cleared when a new delivery picks
 * the step up.
 */
@Testcontainers
@SpringBootTest
@DirtiesContext
class ClipWaitingLineIT extends AbstractWorkflowModuleIT {

    private static final VendorWait COLD_START = new VendorWait(VendorWait.Phase.STARTING_MACHINE, null, 420, 660);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoSpyBean
    private RealtimeEvents realtimeEvents;

    @Test
    void aHeartbeatWaitStateReachesTheRunResponseOnceAndANewDeliveryClearsIt() {
        UserView user = newUser("clip-waiting-line");
        WorkflowView workflow = newWorkflow(user.id(), false, new NewWorkflowStep("clip", "generate_video", null));
        UUID runId = seedRunningClipStep(workflow.id(), user.id());
        UUID stepId = workflowRunService.getRun(user.id(), runId).steps().get(0).id();
        Instant t0 = Instant.now();

        publish(progress(stepId, runId, MediaProgress.Kind.STARTED, 0, null, t0));
        pollUntil(user.id(), runId, run -> run.steps().get(0).pickedUpAt() != null, Duration.ofSeconds(10));

        publish(progress(stepId, runId, MediaProgress.Kind.HEARTBEAT, 0, COLD_START, t0.plusSeconds(1)));
        RunStepVendorWaitView shown = pollUntil(user.id(), runId, run -> run.steps().get(0).vendorWait() != null,
                Duration.ofSeconds(10)).steps().get(0).vendorWait();
        assertThat(shown.phase()).isEqualTo("starting_machine");
        assertThat(shown.queuePosition()).isNull();
        assertThat(shown.etaMinSeconds()).isEqualTo(420);
        assertThat(shown.etaMaxSeconds()).isEqualTo(660);
        assertThat(shown.reportedAt()).isNotNull();
        int updatesAfterFirst = runUpdates(runId);
        assertThat(updatesAfterFirst).isPositive();

        Timestamp leaseBefore = lease(stepId);
        publish(progress(stepId, runId, MediaProgress.Kind.HEARTBEAT, 0, COLD_START, t0.plusSeconds(31)));
        waitUntil(() -> lease(stepId).after(leaseBefore));
        assertThat(runUpdates(runId)).as("an identical heartbeat publishes no second run update")
                .isEqualTo(updatesAfterFirst);

        publish(progress(stepId, runId, MediaProgress.Kind.STARTED, 1, null, t0.plusSeconds(60)));
        pollUntil(user.id(), runId, run -> run.steps().get(0).vendorWait() == null, Duration.ofSeconds(10));
        assertThat(runUpdates(runId)).isGreaterThan(updatesAfterFirst);
    }

    private static MediaProgress progress(UUID stepId, UUID runId, MediaProgress.Kind kind, int deliveryCount,
            VendorWait wait, Instant at) {
        return new MediaProgress("1", stepId, runId, 1, deliveryCount, kind, null, null, at, null, wait);
    }

    private void publish(MediaProgress progress) {
        transactionTemplate.executeWithoutResult(status -> events.publishEvent(new MediaJobProgressed(progress)));
    }

    private int runUpdates(UUID runId) {
        return (int) Mockito.mockingDetails(realtimeEvents).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("publish")
                        && ("run:" + runId).equals(call.getArgument(0)))
                .count();
    }

    private Timestamp lease(UUID stepId) {
        return jdbcTemplate.queryForObject("SELECT lease_until FROM run_step WHERE id = ?", Timestamp.class, stepId);
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) {
        Instant deadline = Instant.now().plusSeconds(10);
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("condition not reached in 10 s");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted", e);
            }
        }
    }

    /** A running clip step nobody has picked up yet, as the dispatch leaves it. */
    private UUID seedRunningClipStep(UUID workflowId, UUID ownerId) {
        UUID runId = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update("INSERT INTO workflow_run (id, workflow_id, owner_id, status, input, started_at) "
                + "VALUES (?, ?, ?, 'running', 'in', ?)", runId, workflowId, ownerId, now);
        jdbcTemplate.update("INSERT INTO run_step (id, run_id, step_order, type, status, input, started_at, "
                + "queue_deadline) VALUES (?, ?, 1, 'generate_video', 'running', 'in', ?, ?)",
                UUID.randomUUID(), runId, now, Timestamp.from(Instant.now().plusSeconds(1800)));
        return runId;
    }
}
