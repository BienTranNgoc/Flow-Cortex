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
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/** What stays on the row of a workflow deleted for good, against a real Postgres. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "spring.flyway.locations=filesystem:${flowcortex.migrations.dir}",
        "spring.flyway.postgresql.transactional-lock=false",
        "spring.jpa.hibernate.ddl-auto=validate"
})
@Import(WorkflowTrashStore.class)
@Testcontainers
class WorkflowPurgeIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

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
