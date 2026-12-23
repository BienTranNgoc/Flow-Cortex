package com.flowcortex.workflow.application;

import com.flowcortex.shared.web.LocalizedMessage;
import com.flowcortex.shared.web.UnprocessableEntityException;
import com.flowcortex.workflow.domain.RunStep;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses to start steps over again when an earlier run of them sent a message, or may have, until the member says
 * to send it again. A message sent by a workflow the steps call counts too.
 */
@Component
class DeliveryRepeats {

    static final String CODE = "DELIVERY_REPEAT_UNCONFIRMED";

    /**
     * The first of the deliveries that did not fail, of each step and of every run it called, a sent one before an
     * unclear one. All the runs that did the same step over again share its origin.
     */
    private static final String DELIVERED = """
            WITH RECURSIVE reached(step_order, origin) AS (
                SELECT * FROM unnest(CAST(? AS integer[]), CAST(? AS uuid[]))
                UNION
                SELECT reached.step_order, COALESCE(called.origin_step_id, called.id)
                FROM reached
                JOIN run_step copy ON copy.id = reached.origin OR copy.origin_step_id = reached.origin
                JOIN workflow_run child ON child.parent_step_id = copy.id
                JOIN run_step called ON called.run_id = child.id
                WHERE copy.type = 'workflow.call' AND (called.type LIKE '%.deliver' OR called.type = 'workflow.call')
            )
            SELECT reached.step_order, delivery.status = 'sent' AS sent
            FROM reached JOIN workflow_delivery delivery ON delivery.origin_step_id = reached.origin
            WHERE delivery.status <> 'failed'
            ORDER BY sent DESC, reached.step_order LIMIT 1
            """;

    private record Root(int stepOrder, UUID origin) {
    }

    private record Delivered(int stepOrder, boolean sent) {
    }

    private final JdbcTemplate jdbc;

    DeliveryRepeats(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether a step of this type sends a message, or calls a workflow that may. */
    static boolean mayDeliver(String stepType) {
        return DeliveryStepExecutor.delivers(stepType) || WorkflowCallStepExecutor.TYPE.equals(stepType);
    }

    /** @throws UnprocessableEntityException with {@link #CODE} when one of {@code steps} would repeat a message */
    void requireNothingSentBy(List<RunStep> steps) {
        requireNothingSent(steps.stream().filter(step -> mayDeliver(step.getType()))
                .map(step -> new Root(step.getStepOrder(), step.origin())).toList());
    }

    /** {@link #requireNothingSentBy} for every step of the runs {@code runIds}. */
    void requireNothingSentByRuns(Collection<UUID> runIds) {
        if (runIds.isEmpty()) {
            return;
        }
        requireNothingSent(jdbc.query("SELECT step_order, COALESCE(origin_step_id, id) AS origin FROM run_step "
                        + "WHERE run_id = ANY (CAST(? AS uuid[])) "
                        + "AND (type LIKE '%.deliver' OR type = 'workflow.call')",
                (row, index) -> new Root(row.getInt("step_order"), row.getObject("origin", UUID.class)),
                array(runIds)));
    }

    private void requireNothingSent(List<Root> roots) {
        if (roots.isEmpty()) {
            return;
        }
        List<Delivered> found = jdbc.query(DELIVERED,
                (row, index) -> new Delivered(row.getInt("step_order"), row.getBoolean("sent")),
                array(roots.stream().map(Root::stepOrder).toList()), array(roots.stream().map(Root::origin).toList()));
        if (found.isEmpty()) {
            return;
        }
        int order = found.getFirst().stepOrder();
        LocalizedMessage message = found.getFirst().sent()
                ? new LocalizedMessage("workflow.deliveryRepeat.sent", order)
                : new LocalizedMessage("workflow.deliveryRepeat.unclear", order);
        throw new UnprocessableEntityException(message, CODE, Map.of("step" + order, message));
    }

    /** The text form of a Postgres array; the values are numbers and ids, which need no quoting. */
    private static String array(Collection<?> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}"));
    }
}
