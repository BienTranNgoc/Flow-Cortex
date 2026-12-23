package com.flowcortex.app.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.user.api.UserView;
import com.flowcortex.workflow.api.NewWorkflowStep;
import com.flowcortex.workflow.api.RunOptions;
import com.flowcortex.workflow.api.RunView;
import com.flowcortex.workflow.api.WorkflowView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Steps that read and write a workflow's data store through the real engine, and whose data they may touch. */
@Testcontainers
@SpringBootTest(properties = "flowcortex.workflow.reaper-interval-ms=3600000")
class WorkflowDataStoreRunIT extends AbstractWorkflowModuleIT {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theOwnersStepsReadAnEntryByItsKeyAlsoAsTheFirstStep() {
        UserView ana = newUser("dsr-owner");
        WorkflowView workflow = newWorkflow(ana.id(), false,
                new NewWorkflowStep("first", "echo", "{data:brand.tone}"),
                new NewWorkflowStep("second", "echo", "{data:prices}"));
        putEntry(workflow.id(), "brand.tone", "\"thân thiện\"", false);
        putEntry(workflow.id(), "prices", "{\"a\":1.00}", false);

        RunView run = runToEnd(ana, workflow, "unused");

        assertThat(run.status()).isEqualTo("completed");
        assertThat(run.steps().get(0).output()).isEqualTo("thân thiện");
        assertThat(run.steps().get(1).output()).isEqualTo("{\"a\":1.00}");
    }

    @Test
    void anotherMemberReadsAnEntryOnlyWhileItIsMarkedAndCannotTellPrivateFromAbsent() {
        UserView ana = newUser("dsr-ana");
        UserView ben = newUser("dsr-ben");
        WorkflowView workflow = newWorkflow(ana.id(), true, new NewWorkflowStep("read", "echo", "{data:notes}"));

        RunView absent = runToEnd(ben, workflow, "x");
        putEntry(workflow.id(), "notes", "\"token-123\"", false);
        RunView unmarked = runToEnd(ben, workflow, "x");

        assertThat(unmarked.status()).isEqualTo("error");
        assertThat(unmarked.steps().get(0).errorCode()).isEqualTo("data_store_key_not_found");
        assertThat(unmarked.steps().get(0).errorMessage()).contains("notes")
                .isEqualTo(absent.steps().get(0).errorMessage());
        assertThat(String.valueOf(unmarked)).doesNotContain("token-123");
        assertThat(runToEnd(ana, workflow, "x").status()).isEqualTo("completed");

        putEntry(workflow.id(), "notes", "\"token-123\"", true);
        assertThat(runToEnd(ben, workflow, "x").steps().get(0).output()).isEqualTo("token-123");
    }

    @Test
    void anotherMemberLoadsATemplateOnlyWhileItIsMarked() {
        UserView ana = newUser("dsr-tpl-ana");
        UserView ben = newUser("dsr-tpl-ben");
        WorkflowView workflow = newWorkflow(ana.id(), true, new NewWorkflowStep("load", "load_template", null));
        putEntry(workflow.id(), "promo", "{\"data\":{\"brief\":\"Sale\"}}", false);
        jdbc.update("UPDATE workflow_data_store SET data_type = 'template' WHERE workflow_id = ?", workflow.id());
        String input = "{\"template\":\"promo\"}";

        assertThat(runToEnd(ben, workflow, input).steps().get(0).errorCode()).isEqualTo("load_template_not_found");
        assertThat(runToEnd(ana, workflow, input).status()).isEqualTo("completed");

        jdbc.update("UPDATE workflow_data_store SET readable_by_runners = true WHERE workflow_id = ?", workflow.id());
        assertThat(runToEnd(ben, workflow, input).status()).isEqualTo("completed");
    }

    @Test
    void theOwnersRunWritesAnEntrySaysWhatItWroteAndALaterStepReadsIt() {
        UserView ana = newUser("dsr-write");
        WorkflowView workflow = newWorkflow(ana.id(), false,
                new NewWorkflowStep("save", "data_store.set", null, "{\"key\":\"last\"}"),
                new NewWorkflowStep("read", "echo", "{data:last}"));

        RunView run = runToEnd(ana, workflow, "{\"price\":2.50}");

        assertThat(run.status()).isEqualTo("completed");
        assertThat(run.steps().get(0).output())
                .isEqualTo("{\"key\":\"last\",\"dataType\":\"json\",\"sizeBytes\":14}");
        assertThat(run.steps().get(1).output()).isEqualTo("{\"price\":2.50}");
        assertThat(jdbc.queryForObject("SELECT readable_by_runners FROM workflow_data_store WHERE workflow_id = ?",
                Boolean.class, workflow.id())).isFalse();
    }

    @Test
    void anotherMembersRunNeverWritesNotEvenAMarkedEntry() {
        UserView ana = newUser("dsr-nw-ana");
        UserView ben = newUser("dsr-nw-ben");
        WorkflowView workflow = newWorkflow(ana.id(), true,
                new NewWorkflowStep("save", "data_store.set", null, "{\"key\":\"last\"}"));
        putEntry(workflow.id(), "last", "\"ana's\"", true);

        RunView run = runToEnd(ben, workflow, "ben's");

        assertThat(run.steps().get(0).errorCode()).isEqualTo("data_store_set_not_owner");
        assertThat(entries(workflow)).singleElement()
                .satisfies(row -> assertThat(row.get("value")).isEqualTo("\"ana's\""));
    }

    @Test
    void runsWritingTheSameKeyAtOnceAllSucceedAndLeaveOneWholeValue() {
        UserView ana = newUser("dsr-race");
        WorkflowView workflow = newWorkflow(ana.id(), false,
                new NewWorkflowStep("save", "data_store.set", null, "{\"key\":\"last\"}"));
        List<String> inputs = List.of("a".repeat(500), "b".repeat(500), "c".repeat(500), "d".repeat(500));

        List<UUID> started = new ArrayList<>();
        for (String input : inputs) {
            started.add(start(ana, workflow, input));
        }
        for (UUID run : started) {
            assertThat(awaitTerminal(ana.id(), run).status()).isEqualTo("completed");
        }
        assertThat(entries(workflow)).singleElement().satisfies(row -> assertThat(inputs)
                .contains(((String) row.get("value")).replace("\"", "")));

        runToEnd(ana, workflow, "the last one");
        assertThat(entries(workflow)).singleElement()
                .satisfies(row -> assertThat(row.get("value")).isEqualTo("\"the last one\""));
    }

    private List<Map<String, Object>> entries(WorkflowView workflow) {
        return jdbc.queryForList("SELECT key, value::text AS value FROM workflow_data_store WHERE workflow_id = ?",
                workflow.id());
    }

    private UUID start(UserView member, WorkflowView workflow, String input) {
        return workflowRunService.startRun(member.id(), workflow.id(), input, null, null, null, RunOptions.DEFAULTS,
                true).id();
    }

    private RunView runToEnd(UserView member, WorkflowView workflow, String input) {
        return awaitTerminal(member.id(), start(member, workflow, input));
    }

    private void putEntry(UUID workflowId, String key, String json, boolean marked) {
        jdbc.update("INSERT INTO workflow_data_store (id, workflow_id, key, data_type, value, size_bytes,"
                + " readable_by_runners, created_at, updated_at) VALUES (?, ?, ?, 'json', ?::jsonb, ?, ?, now(), now())"
                + " ON CONFLICT (workflow_id, key) DO UPDATE SET value = excluded.value,"
                + " readable_by_runners = excluded.readable_by_runners",
                UUID.randomUUID(), workflowId, key, json, json.length(), marked);
    }
}
