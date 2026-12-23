package com.flowcortex.workflow.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.flowcortex.workflow.api.ParamField;
import com.flowcortex.workflow.api.StepParamSchema;
import com.flowcortex.workflow.application.compute.ComputeException;
import com.flowcortex.workflow.application.compute.Expression;
import com.flowcortex.workflow.application.compute.TableChart;
import com.flowcortex.workflow.application.compute.TableQuery;
import com.flowcortex.workflow.application.compute.TableQuery.Aggregate;
import com.flowcortex.workflow.application.compute.TableQuery.Computed;
import com.flowcortex.workflow.application.compute.TableQuery.Filter;
import com.flowcortex.workflow.application.compute.TableQuery.Fn;
import com.flowcortex.workflow.application.compute.TableQuery.Op;
import com.flowcortex.workflow.application.compute.TableQuery.Sort;
import com.flowcortex.workflow.application.document.TableData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The settings of {@code table.compute} and {@code table.chart}: their schemas, cross-field rules and reading. */
final class TableStepConfig {

    private static final int MAX_NAME = 100;
    private static final int MAX_VALUE = 500;
    private static final int MAX_TITLE = 200;
    private static final int MAX_PARTS = 10;

    private TableStepConfig() {
    }

    static StepParamSchema computeSchema() {
        return StepParamSchema.closed(
                ParamField.list("filters", true, column("column").asRequired(),
                        ParamField.choice("op", wireNames(Op.values())).asRequired(),
                        ParamField.text("value").withMaxLength(MAX_VALUE)).withMaxItems(MAX_PARTS),
                ParamField.object("computed", true, ParamField.text("name").asRequired().withMaxLength(MAX_NAME),
                        ParamField.text("expression").asRequired().withMaxLength(Expression.MAX_LENGTH)),
                ParamField.list("groupBy", false).withMaxItems(MAX_PARTS),
                ParamField.list("aggregates", true, ParamField.choice("fn", wireNames(Fn.values())).asRequired(),
                        column("column"), ParamField.text("as").withMaxLength(MAX_NAME)).withMaxItems(MAX_PARTS),
                ParamField.list("sort", true, column("column").asRequired(),
                        ParamField.choice("direction", List.of("asc", "desc")).withDefault("asc"))
                        .withMaxItems(MAX_PARTS),
                ParamField.integer("limit").between(1, TableData.MAX_ROWS));
    }

    static StepParamSchema chartSchema() {
        return StepParamSchema.closed(
                ParamField.choice("type", List.of("bar", "line", "pie")).asRequired().withDefault("bar"),
                ParamField.text("title").withMaxLength(MAX_TITLE),
                column("label").asRequired(),
                ParamField.list("values", false).asRequired().withMaxItems(TableChart.MAX_VALUES));
    }

    private static ParamField column(String key) {
        return ParamField.text(key).withMaxLength(TableData.MAX_COLUMN_NAME);
    }

    private static List<String> wireNames(Enum<?>[] values) {
        return Arrays.stream(values).map(value -> value.name().toLowerCase(Locale.ROOT)).toList();
    }

    /** The rules the schema cannot state; a wrong shape is left for the schema to name. */
    static String computeFault(String config) {
        JsonNode root = WorkStepConfig.parse(config);
        String fault = WorkStepConfig.textListFault(root, "groupBy", TableData.MAX_COLUMN_NAME);
        if (fault != null) {
            return fault;
        }
        for (JsonNode filter : root.path("filters")) {
            boolean needsValue = !List.of("empty", "not_empty").contains(filter.path("op").asText());
            if (needsValue && WorkStepConfig.text(filter, "value") == null) {
                return "filters: this condition needs a value";
            }
        }
        String expression = WorkStepConfig.text(root.path("computed"), "expression");
        if (expression != null) {
            try {
                Expression.parse(expression);
            } catch (ComputeException e) {
                return "computed.expression: " + e.getMessage();
            }
        }
        Set<String> names = new HashSet<>();
        for (String column : WorkStepConfig.texts(root, "groupBy")) {
            if (!names.add(column)) {
                return "groupBy: a column is named twice";
            }
        }
        for (JsonNode aggregate : root.path("aggregates")) {
            if (WorkStepConfig.text(aggregate, "column") == null && !"count".equals(aggregate.path("fn").asText())) {
                return "aggregates: every total but a count needs a column";
            }
            if (!names.add(nameOf(aggregate))) {
                return "aggregates: two columns of the result have the same name";
            }
        }
        return null;
    }

    static String chartFault(String config) {
        JsonNode root = WorkStepConfig.parse(config);
        String fault = WorkStepConfig.textListFault(root, "values", TableData.MAX_COLUMN_NAME);
        if (fault != null) {
            return fault;
        }
        List<String> values = WorkStepConfig.texts(root, "values");
        if (root.path("values").isArray() && values.isEmpty()) {
            return "values: name at least one column";
        }
        if ("pie".equals(root.path("type").asText()) && values.size() > 1) {
            return "values: a pie shows one column";
        }
        Set<String> names = new HashSet<>(values);
        return names.size() < values.size() || names.contains(root.path("label").asText())
                ? "values: a column is named twice" : null;
    }

    /** The chosen name of a total, or one made of the function and its column. */
    private static String nameOf(JsonNode aggregate) {
        String name = WorkStepConfig.text(aggregate, "as");
        if (name != null) {
            return name;
        }
        String column = WorkStepConfig.text(aggregate, "column");
        return aggregate.path("fn").asText() + (column == null ? "" : " " + column);
    }

    static TableQuery query(JsonNode config) {
        List<Filter> filters = new ArrayList<>();
        config.path("filters").forEach(filter -> filters.add(new Filter(filter.path("column").asText(),
                Op.valueOf(filter.path("op").asText().toUpperCase(Locale.ROOT)),
                WorkStepConfig.text(filter, "value"))));
        JsonNode computed = config.path("computed");
        List<Aggregate> aggregates = new ArrayList<>();
        config.path("aggregates").forEach(aggregate -> aggregates.add(new Aggregate(
                WorkStepConfig.text(aggregate, "column"),
                Fn.valueOf(aggregate.path("fn").asText().toUpperCase(Locale.ROOT)), nameOf(aggregate))));
        List<Sort> sort = new ArrayList<>();
        config.path("sort").forEach(by -> sort.add(new Sort(by.path("column").asText(),
                "desc".equals(by.path("direction").asText()))));
        return new TableQuery(filters, computed.isObject()
                ? new Computed(computed.path("name").asText().strip(),
                        Expression.parse(computed.path("expression").asText()))
                : null, WorkStepConfig.texts(config, "groupBy"), aggregates, sort, config.path("limit").asInt(0));
    }

    static TableChart chart(JsonNode config) {
        String title = WorkStepConfig.text(config, "title");
        return new TableChart(config.path("type").asText("bar"), title == null ? "" : title.strip(),
                config.path("label").asText(), WorkStepConfig.texts(config, "values"));
    }
}
