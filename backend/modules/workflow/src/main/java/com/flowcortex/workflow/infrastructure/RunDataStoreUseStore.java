package com.flowcortex.workflow.infrastructure;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** The steps behind finished runs that read a data store. */
@Repository
public class RunDataStoreUseStore {

    /** {@code rootRunId} is the asked-for run; {@code workflowId} the one whose store the step read. */
    public record StepUse(UUID rootRunId, UUID workflowId, String type, String inputRef, String input) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public RunDataStoreUseStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Follows each step of the runs to its items, to the runs it started and to the step a retry copied it from, at
     * any depth. A {@code load_template} step is returned even when it found nothing.
     */
    public List<StepUse> findReads(Collection<UUID> runIds) {
        if (runIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("WITH RECURSIVE behind AS ("
                + "SELECT run_id AS root, id, reused_from_step_id FROM run_step WHERE run_id IN (:ids) "
                + "UNION SELECT behind.root, found.id, found.reused_from_step_id FROM behind CROSS JOIN LATERAL ("
                + "SELECT id, reused_from_step_id FROM run_step WHERE id = behind.reused_from_step_id "
                + "UNION ALL SELECT id, reused_from_step_id FROM run_step WHERE parent_step_id = behind.id "
                + "UNION ALL SELECT step.id, step.reused_from_step_id FROM workflow_run child "
                + "JOIN run_step step ON step.run_id = child.id WHERE child.parent_step_id = behind.id) found) "
                + "SELECT behind.root, run.workflow_id, step.type, step.input_ref, step.input "
                + "FROM behind JOIN run_step step ON step.id = behind.id JOIN workflow_run run ON run.id = step.run_id "
                + "WHERE step.type = 'load_template' OR (step.input_ref LIKE '{data:%' "
                + "AND (step.input IS NOT NULL OR step.status = 'completed')) "
                + "ORDER BY run.started_at, step.step_order",
                new MapSqlParameterSource("ids", runIds),
                (rs, row) -> new StepUse(rs.getObject("root", UUID.class), rs.getObject("workflow_id", UUID.class),
                        rs.getString("type"), rs.getString("input_ref"), rs.getString("input")));
    }
}
