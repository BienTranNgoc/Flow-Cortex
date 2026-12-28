package com.flowcortex.workflow.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowcortex.workflow.domain.Workflow;
import com.flowcortex.workflow.domain.WorkflowRun;
import com.flowcortex.workflow.infrastructure.WorkflowRepository;
import com.flowcortex.workflow.infrastructure.WorkflowRunRepository;
import com.flowcortex.workflow.infrastructure.WorkflowTrashStore;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** What stays on the row of a workflow deleted for good, against a real Postgres. */
@Import(WorkflowTrashStore.class)
class WorkflowPurgeIT extends AbstractWorkflowDataJpaIT {

    @Autowired
    private WorkflowTrashStore trash;

    @Autowired
    private WorkflowRepository workflows;

    @Autowired
    private WorkflowRunRepository runs;

    @Autowired
    private JdbcTemplate db;

    @Test
    void aRowKeptForItsRunsLosesItsInputForm() {
        UUID owner = UUID.randomUUID();
        Workflow workflow = new Workflow(UUID.randomUUID(), owner, "Kept", false);
        workflow.setInputForm("[{\"key\":\"topic\",\"label\":\"Topic\",\"type\":\"short_text\",\"required\":true}]");
        workflows.saveAndFlush(workflow);
        runs.saveAndFlush(new WorkflowRun(UUID.randomUUID(), workflow.getId(), owner, "in", Instant.now()));
        db.update("UPDATE workflow SET deleted_at = now() WHERE id = ?", workflow.getId());

        assertThat(trash.purge(workflow.getId(), Instant.now())).isFalse();

        assertThat(db.queryForMap("SELECT name, input_form FROM workflow WHERE id = ?", workflow.getId()))
                .containsEntry("name", "Kept").containsEntry("input_form", null);
    }
}
