package com.flowcortex.workflow.application.compute;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.application.document.TableData;
import java.util.List;

/**
 * A chart as data: which columns to draw and the rows holding just those. The rows sit under {@code rows}, so an
 * export or another table step reads them as a table.
 */
public record TableChart(String type, String title, String label, List<String> values) {

    /** More series than this cannot be told apart by colour. */
    public static final int MAX_VALUES = 4;

    /** @throws ComputeException as {@link TableComputer#compute} */
    public String write(TableData table, ComputeBudget budget) {
        ObjectNode chart = JsonNodeFactory.instance.objectNode().put("type", type).put("title", title)
                .put("label", label);
        values.forEach(chart.putArray("values")::add);
        return "{\"chart\":" + chart + ",\"rows\":" + TableComputer.chartRows(table, label, values, budget) + "}";
    }
}
