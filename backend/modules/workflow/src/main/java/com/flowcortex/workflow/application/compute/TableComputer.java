package com.flowcortex.workflow.application.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowcortex.workflow.application.compute.TableQuery.Aggregate;
import com.flowcortex.workflow.application.compute.TableQuery.Computed;
import com.flowcortex.workflow.application.compute.TableQuery.Filter;
import com.flowcortex.workflow.application.compute.TableQuery.Fn;
import com.flowcortex.workflow.application.compute.TableQuery.Sort;
import com.flowcortex.workflow.application.document.TableData;
import java.math.BigDecimal;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Runs a {@link TableQuery} on a table under one {@link ComputeBudget}. */
public final class TableComputer {

    /** Only this much of a text decides its place in a sort. */
    private static final int SORT_CHARACTERS = 200;

    /** A row and its 1-based place in the table it came from, which is what a failure names. */
    private record Row(int number, List<JsonNode> cells) {
    }

    private final ComputeBudget budget;
    private List<String> columns;
    private List<Row> rows;

    private TableComputer(TableData table, ComputeBudget budget) {
        this.budget = budget;
        this.columns = table.columns();
        this.rows = new ArrayList<>(table.rows().size());
        for (List<JsonNode> cells : table.rows()) {
            this.rows.add(new Row(this.rows.size() + 1, cells));
        }
    }

    /**
     * The computed rows as a JSON array of row objects, the shape every table step reads.
     *
     * @throws ComputeException when a column is missing, a cell to compute with is no number, or the budget is used up
     */
    public static String compute(TableData table, TableQuery query, ComputeBudget budget) {
        TableComputer computer = new TableComputer(table, budget);
        computer.filter(query.filters());
        if (query.computed() != null) {
            computer.addColumn(query.computed());
        }
        if (query.groups()) {
            computer.group(query.groupBy(), query.aggregates());
        }
        computer.sort(query.sort());
        if (query.limit() > 0 && computer.rows.size() > query.limit()) {
            computer.rows = computer.rows.subList(0, query.limit());
        }
        return computer.write();
    }

    /**
     * The label column and the number columns of a table for a chart, the numbers as numbers and a blank cell as null.
     *
     * @throws ComputeException as {@link #compute}
     */
    static String chartRows(TableData table, String label, List<String> values, ComputeBudget budget) {
        TableComputer computer = new TableComputer(table, budget);
        int labelAt = computer.indexOf(label);
        List<Integer> valuesAt = values.stream().map(computer::indexOf).toList();
        List<Row> picked = new ArrayList<>(computer.rows.size());
        for (Row row : computer.rows) {
            List<JsonNode> cells = new ArrayList<>();
            cells.add(JsonNodeFactory.instance.textNode(TableData.display(row.cells().get(labelAt))));
            for (int i = 0; i < valuesAt.size(); i++) {
                budget.tick();
                cells.add(CellNumbers.cell(number(row, valuesAt.get(i), values.get(i))));
            }
            picked.add(new Row(row.number(), cells));
        }
        List<String> names = new ArrayList<>(List.of(label));
        names.addAll(values);
        computer.columns = names;
        computer.rows = picked;
        return computer.write();
    }

    private int indexOf(String column) {
        int index = columns.indexOf(column);
        if (index < 0) {
            throw ComputeException.columnMissing(column);
        }
        return index;
    }

    /** The number of a cell, {@code null} when it is blank. */
    private static BigDecimal number(Row row, int index, String column) {
        JsonNode cell = row.cells().get(index);
        if (CellNumbers.isBlank(cell)) {
            return null;
        }
        return CellNumbers.read(cell).orElseThrow(() -> ComputeException.notANumber(row.number(), column));
    }

    private void filter(List<Filter> filters) {
        for (Filter filter : filters) {
            int index = indexOf(filter.column());
            Optional<BigDecimal> number = filter.value() == null ? Optional.empty() : CellNumbers.read(filter.value());
            List<Row> kept = new ArrayList<>();
            for (Row row : rows) {
                budget.tick();
                if (accepts(filter, number, row.cells().get(index))) {
                    kept.add(row);
                }
            }
            rows = kept;
        }
    }

    /** A blank cell is only ever "empty" or "not equal"; an order compares two numbers or two texts, never a mix. */
    private static boolean accepts(Filter filter, Optional<BigDecimal> number, JsonNode cell) {
        boolean blank = CellNumbers.isBlank(cell);
        switch (filter.op()) {
            case EMPTY -> {
                return blank;
            }
            case NOT_EMPTY -> {
                return !blank;
            }
            default -> {
                if (blank) {
                    return filter.op() == TableQuery.Op.NEQ;
                }
            }
        }
        String text = TableData.display(cell).strip();
        String wanted = filter.value().strip();
        if (filter.op() == TableQuery.Op.CONTAINS) {
            return text.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT));
        }
        Optional<BigDecimal> value = CellNumbers.read(cell);
        if (value.isPresent() != number.isPresent()) {
            return filter.op() == TableQuery.Op.NEQ;
        }
        int order = value.isPresent() ? value.get().compareTo(number.orElseThrow()) : text.compareTo(wanted);
        return switch (filter.op()) {
            case EQ -> order == 0;
            case NEQ -> order != 0;
            case GT -> order > 0;
            case GTE -> order >= 0;
            case LT -> order < 0;
            case LTE -> order <= 0;
            default -> throw new IllegalStateException("Not an order: " + filter.op());
        };
    }

    /** Adds the column at the end, or in place of the one that has its name. */
    private void addColumn(Computed computed) {
        Map<String, Integer> used = new LinkedHashMap<>();
        computed.expression().columns().forEach(column -> used.put(column, indexOf(column)));
        int replaced = columns.indexOf(computed.name());
        List<Row> widened = new ArrayList<>(rows.size());
        for (Row row : rows) {
            budget.tick();
            JsonNode value = made(computed.expression().evaluate(column -> number(row, used.get(column), column)));
            List<JsonNode> cells = new ArrayList<>(row.cells());
            if (replaced < 0) {
                cells.add(value);
            } else {
                cells.set(replaced, value);
            }
            widened.add(new Row(row.number(), cells));
        }
        if (replaced < 0) {
            List<String> names = new ArrayList<>(columns);
            names.add(computed.name());
            columns = names;
        }
        rows = widened;
    }

    private JsonNode made(BigDecimal number) {
        JsonNode cell = CellNumbers.cell(number);
        budget.spend(cell.toString().length());
        return cell;
    }

    private void group(List<String> groupBy, List<Aggregate> aggregates) {
        List<Integer> keysAt = groupBy.stream().map(this::indexOf).toList();
        List<Integer> totalsAt = aggregates.stream()
                .map(total -> total.column() == null ? -1 : indexOf(total.column())).toList();
        Map<List<String>, List<Row>> groups = new LinkedHashMap<>();
        if (keysAt.isEmpty()) {
            groups.put(List.of(), rows);
        } else {
            for (Row row : rows) {
                budget.tick();
                groups.computeIfAbsent(keysAt.stream().map(at -> TableData.display(row.cells().get(at)).strip())
                        .toList(), key -> new ArrayList<>()).add(row);
            }
        }
        List<Row> grouped = new ArrayList<>(groups.size());
        for (List<Row> members : groups.values()) {
            List<JsonNode> cells = new ArrayList<>();
            keysAt.forEach(at -> cells.add(members.getFirst().cells().get(at)));
            for (int i = 0; i < aggregates.size(); i++) {
                cells.add(made(total(aggregates.get(i), totalsAt.get(i), members)));
            }
            grouped.add(new Row(grouped.size() + 1, cells));
        }
        List<String> names = new ArrayList<>(groupBy);
        aggregates.forEach(total -> names.add(total.name()));
        columns = names;
        rows = grouped;
    }

    /** Blank cells are left out of every total; a total of nothing but blanks is blank, except a count or a sum. */
    private BigDecimal total(Aggregate aggregate, int index, List<Row> members) {
        BigDecimal result = null;
        int count = 0;
        for (Row row : members) {
            budget.tick();
            if (aggregate.fn() == Fn.COUNT) {
                count += index < 0 || !CellNumbers.isBlank(row.cells().get(index)) ? 1 : 0;
                continue;
            }
            BigDecimal value = number(row, index, aggregate.column());
            if (value == null) {
                continue;
            }
            count++;
            if (result == null) {
                result = value;
            } else {
                result = switch (aggregate.fn()) {
                    case MIN -> result.min(value);
                    case MAX -> result.max(value);
                    default -> CellNumbers.checked(result.add(value));
                };
            }
        }
        return switch (aggregate.fn()) {
            case COUNT -> BigDecimal.valueOf(count);
            case SUM -> result == null ? BigDecimal.ZERO : result;
            case AVERAGE -> result == null ? null : CellNumbers.divide(result, BigDecimal.valueOf(count));
            default -> result;
        };
    }

    /** What decides a cell's place: numbers before texts, blanks last whatever the direction. */
    private record SortKey(BigDecimal number, String text) {

        static SortKey of(JsonNode cell) {
            if (CellNumbers.isBlank(cell)) {
                return new SortKey(null, null);
            }
            String text = TableData.display(cell).strip();
            return CellNumbers.read(cell).map(number -> new SortKey(number, null)).orElseGet(
                    () -> new SortKey(null, text.substring(0, Math.min(text.length(), SORT_CHARACTERS))));
        }

        boolean blank() {
            return number == null && text == null;
        }

        int compareTo(SortKey other, Collator collator) {
            if (number != null && other.number != null) {
                return number.compareTo(other.number);
            }
            if (number != null || other.number != null) {
                return number != null ? -1 : 1;
            }
            return collator.compare(text, other.text);
        }
    }

    private record Sortable(Row row, List<SortKey> keys) {
    }

    private void sort(List<Sort> sort) {
        if (sort.isEmpty()) {
            return;
        }
        List<Integer> at = sort.stream().map(by -> indexOf(by.column())).toList();
        Collator collator = Collator.getInstance(Locale.of("vi"));
        List<Sortable> sortable = new ArrayList<>(rows.size());
        for (Row row : rows) {
            budget.tick();
            sortable.add(new Sortable(row, at.stream().map(index -> SortKey.of(row.cells().get(index))).toList()));
        }
        Comparator<Sortable> order = (first, second) -> {
            budget.tick();
            for (int i = 0; i < sort.size(); i++) {
                SortKey left = first.keys().get(i);
                SortKey right = second.keys().get(i);
                if (left.blank() || right.blank()) {
                    if (left.blank() != right.blank()) {
                        return left.blank() ? 1 : -1;
                    }
                    continue;
                }
                int compared = left.compareTo(right, collator);
                if (compared != 0) {
                    return sort.get(i).descending() ? -compared : compared;
                }
            }
            return 0;
        };
        sortable.sort(order);
        rows = sortable.stream().map(Sortable::row).toList();
    }

    private String write() {
        StringBuilder json = new StringBuilder("[");
        for (Row row : rows) {
            budget.tick();
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            for (int i = 0; i < columns.size(); i++) {
                node.set(columns.get(i), row.cells().get(i));
            }
            String written = node.toString();
            budget.spend(written.length() + 1L);
            json.append(json.length() > 1 ? "," : "").append(written);
        }
        return json.append(']').toString();
    }
}
