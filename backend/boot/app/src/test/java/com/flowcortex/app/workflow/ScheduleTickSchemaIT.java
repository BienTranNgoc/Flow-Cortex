package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowcortex.workflow.api.NewWorkflowStep;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** The constraints and indexes of {@code V2026.12.06.500__schedule_tick.sql}, against the real schema. */
@SpringBootTest
class ScheduleTickSchemaIT extends AbstractWorkflowModuleIT {

    private static final Instant SLOT = Instant.parse("2030-01-01T01:00:00Z");

    @Autowired
    private JdbcTemplate jdbc;

    private UUID workflow() {
        UUID owner = newUser("tick-schema").id();
        return newWorkflow(owner, false, new NewWorkflowStep("only", "echo", null)).id();
    }

    private UUID activeSchedule(UUID workflow) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO workflow_schedule (id, owner_id, workflow_id, frequency, local_time, time_zone, "
                + "status, next_run_at, acknowledge_cost, created_at, updated_at) "
                + "VALUES (?, ?, ?, 'daily', '08:00', 'UTC', 'active', now(), false, now(), now())", id,
                UUID.randomUUID(), workflow);
        return id;
    }

    private void fire(UUID workflow, UUID schedule, String trigger, Instant scheduledAt) {
        jdbc.update("INSERT INTO workflow_schedule_fire (id, owner_id, workflow_id, schedule_id, trigger, "
                + "scheduled_at, status, request_key, created_at) VALUES (?, ?, ?, ?, ?, ?, 'starting', ?, now())",
                UUID.randomUUID(), UUID.randomUUID(), workflow, schedule, trigger, Timestamp.from(scheduledAt),
                "k-" + UUID.randomUUID());
    }

    @Test
    void anActiveRowWithAReasonIsRefused() {
        UUID schedule = activeSchedule(workflow());

        assertThatThrownBy(() -> jdbc.update("UPDATE workflow_schedule SET pause_reason = 'ruleInvalid' WHERE id = ?",
                schedule)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anUnknownReasonIsRefused() {
        UUID schedule = activeSchedule(workflow());

        assertThatThrownBy(() -> jdbc.update("UPDATE workflow_schedule SET status = 'paused', paused_at = now(), "
                + "next_run_at = NULL, pause_reason = 'nope' WHERE id = ?", schedule))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aPausedRowWithAKnownReasonIsAccepted() {
        for (String reason : List.of("workflowUnavailable", "workflowIncomplete", "textInputOnly",
                "connectorNotOwned", "deliveryNotReady", "ruleInvalid")) {
            UUID schedule = activeSchedule(workflow());

            assertThatCode(() -> jdbc.update("UPDATE workflow_schedule SET status = 'paused', paused_at = now(), "
                    + "next_run_at = NULL, pause_reason = ? WHERE id = ?", reason, schedule))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void existingRowsKeepANullReason() {
        UUID schedule = activeSchedule(workflow());

        assertThat(jdbc.queryForObject("SELECT pause_reason FROM workflow_schedule WHERE id = ?", String.class,
                schedule)).isNull();
    }

    @Test
    void aSecondScheduledFireForTheSameSlotIsRefused() {
        UUID workflow = workflow();
        UUID schedule = activeSchedule(workflow);
        fire(workflow, schedule, "scheduled", SLOT);

        assertThatThrownBy(() -> fire(workflow, schedule, "scheduled", SLOT))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void twoManualFiresAtTheSameInstantAreAccepted() {
        UUID workflow = workflow();
        UUID schedule = activeSchedule(workflow);
        fire(workflow, schedule, "manual", SLOT);

        assertThatCode(() -> fire(workflow, schedule, "manual", SLOT)).doesNotThrowAnyException();
    }

    @Test
    void fireRowsOfADeletedScheduleDoNotCollide() {
        UUID workflow = workflow();
        fire(workflow, null, "scheduled", SLOT);

        assertThatCode(() -> fire(workflow, null, "scheduled", SLOT)).doesNotThrowAnyException();
    }

    @Test
    void theDueQueryUsesTheDueIndex() {
        UUID workflow = workflow();
        // Far future, so no tick of another test picks these rows up; removed at the end.
        jdbc.update("INSERT INTO workflow_schedule (id, owner_id, workflow_id, frequency, local_time, time_zone, "
                + "status, next_run_at, acknowledge_cost, created_at, updated_at) "
                + "SELECT gen_random_uuid(), gen_random_uuid(), ?, 'daily', '08:00', 'UTC', 'active', "
                + "TIMESTAMPTZ '2090-01-01 00:00:00+00' + n * INTERVAL '1 minute', false, now(), now() "
                + "FROM generate_series(1, 10000) AS n", workflow);
        try {
            jdbc.execute("ANALYZE workflow_schedule");
            String plan = jdbc.execute((java.sql.Connection connection) -> {
                try (java.sql.Statement statement = connection.createStatement()) {
                    // A small table may be scanned in order; the index must at least be usable for the query.
                    statement.execute("SET enable_seqscan = off");
                    StringBuilder text = new StringBuilder();
                    try (java.sql.ResultSet rows = statement.executeQuery("EXPLAIN SELECT id FROM workflow_schedule "
                            + "WHERE status = 'active' AND next_run_at <= now() ORDER BY next_run_at, id LIMIT 200")) {
                        while (rows.next()) {
                            text.append(rows.getString(1)).append('\n');
                        }
                    }
                    statement.execute("RESET enable_seqscan");
                    return text.toString();
                }
            });
            assertThat(plan).contains("idx_workflow_schedule_due");
        } finally {
            jdbc.update("DELETE FROM workflow_schedule WHERE workflow_id = ?", workflow);
        }
    }

    @Test
    void theIndexesExist() {
        List<String> names = jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE tablename IN "
                + "('workflow_schedule', 'workflow_schedule_fire')", String.class);

        assertThat(names).contains("idx_workflow_schedule_due", "uq_workflow_schedule_fire_slot",
                "idx_workflow_schedule_fire_starting");
    }
}
