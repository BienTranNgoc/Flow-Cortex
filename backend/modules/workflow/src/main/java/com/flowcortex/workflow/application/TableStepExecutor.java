package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.workflow.application.compute.ComputeBudget;
import com.flowcortex.workflow.application.compute.ComputeException;
import com.flowcortex.workflow.application.compute.TableComputer;
import com.flowcortex.workflow.application.document.ExportContent;
import com.flowcortex.workflow.application.document.TableData;
import java.time.Duration;

/** The steps that work on a table inside the application: {@code table.compute} and {@code table.chart}. */
class TableStepExecutor implements StepExecutor {

    static final String COMPUTE = "table.compute";
    static final String CHART = "table.chart";
    static final String TOO_LARGE = "table_too_large";

    private static final Duration DEADLINE = Duration.ofSeconds(20);
    private static final Duration MAX_RUNTIME = Duration.ofSeconds(60);
    /** What the next table step or an export still takes as its input. */
    private static final int MAX_TABLE_OUTPUT = 1_500_000;
    /** The run page draws a result only when it is smaller than 200,000 characters. */
    private static final int MAX_CHART_OUTPUT = 150_000;

    private final String type;

    TableStepExecutor(String type) {
        this.type = type;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public Mode mode() {
        return Mode.INLINE;
    }

    @Override
    public Duration maxRuntime() {
        return MAX_RUNTIME;
    }

    @Override
    public String execute(StepContext context) {
        JsonNode config = WorkStepConfig.require(type, context.config());
        String input = context.input();
        if (input != null && input.length() > ExportStepExecutor.MAX_INPUT) {
            throw new StepFailedException(TOO_LARGE, "The table is too large to work on.");
        }
        try {
            TableData table = TableData.parse(input).orElseThrow(() -> new StepFailedException("table_needs_table",
                    "This step needs a table: a list of rows with the same named values."));
            return CHART.equals(type)
                    ? TableStepConfig.chart(config).write(table, new ComputeBudget(DEADLINE, MAX_CHART_OUTPUT))
                    : TableComputer.compute(table, TableStepConfig.query(config),
                            new ComputeBudget(DEADLINE, MAX_TABLE_OUTPUT));
        } catch (ExportContent.TooLargeException e) {
            throw new StepFailedException(TOO_LARGE, e.getMessage(), e);
        } catch (ComputeException e) {
            throw new StepFailedException(switch (e.fault()) {
                case COLUMN_MISSING -> "table_column_missing";
                case EXPRESSION_INVALID -> "table_expression_invalid";
                case NOT_A_NUMBER -> "table_not_a_number";
                case TOO_LARGE -> TOO_LARGE;
            }, e.getMessage(), e);
        }
    }
}
